package br.com.dito.ditosdk.tracking

import android.os.SystemClock
import android.util.Log
import br.com.dito.ditosdk.EventOff
import br.com.dito.ditosdk.NotificationReadOff
import br.com.dito.ditosdk.service.ActivityMapper
import br.com.dito.ditosdk.service.MobileIngestClientInterface
import br.com.dito.ditosdk.utils.parseISO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

internal class TrackerRetry(
    private val tracker: Tracker,
    private val trackerOffline: TrackerOffline,
    private val client: MobileIngestClientInterface,
    private val mapper: ActivityMapper,
    private val maxRetry: Int = 5,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
    private val isOnline: () -> Boolean = { true },
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {

    private val passLock = Any()
    private var passRunning = false
    private var nextPass = false
    private var nextPassIgnoresBackoff = false
    private var failedAt: Long? = null
    private var scheduledPass: Job? = null

    init {
        // Pelo single-flight, como qualquer outra passada.
        mapper.onDeviceIdAvailable = { uploadEvents() }
    }

    fun uploadEvents() = requestPass(ignoringBackoff = false)

    // Rede nova validada: uma falha anterior não diz nada sobre esta passada. Rede que não validou
    // (pode ser Wi-Fi com WAN morta, que cai e volta) respeita a espera da última falha.
    fun uploadEventsOnReconnect(validated: Boolean = true) = requestPass(ignoringBackoff = validated)

    // Envio ao vivo deu certo: o backend voltou e a espera da última falha não vale mais.
    fun uploadEventsAfterLiveSuccess() {
        synchronized(passLock) { failedAt = null }
        requestPass(ignoringBackoff = true)
    }

    // Uma passada por vez, para nenhuma linha sair em dobro; pedido no meio de uma passada enfileira
    // uma só. Depois de uma falha que gastou tentativa, as passadas esperam a trava (cada passada que
    // falha gasta uma tentativa de cada linha) e uma pulada roda uma vez no fim dela.
    private fun requestPass(ignoringBackoff: Boolean) {
        synchronized(passLock) {
            if (ignoringBackoff) {
                scheduledPass?.cancel()
                scheduledPass = null
            } else if (inBackoff()) {
                Log.w("TrackerRetry", "Passada adiada: houve falha de envio há menos de ${BACKOFF_MS / 1000}s.")
                schedulePassAfterBackoff()
                return
            }
            if (passRunning) {
                nextPass = true
                nextPassIgnoresBackoff = nextPassIgnoresBackoff || ignoringBackoff
                return
            }
            passRunning = true
        }
        scope.launch {
            do {
                val again = finishPass(runPass())
            } while (again)
        }.invokeOnCompletion { cause ->
            // Exceção, cancelamento no meio da passada ou scope já fechado (a passada nem começa) não
            // pode deixar as próximas travadas.
            if (cause != null) synchronized(passLock) {
                passRunning = false
                nextPass = false
                nextPassIgnoresBackoff = false
            }
        }
    }

    /** Fecha a passada; `true` se a enfileirada deve rodar agora. */
    private fun finishPass(failed: Boolean?): Boolean = synchronized(passLock) {
        if (failed != null) failedAt = if (failed) now() else null
        var again = nextPass
        if (again && !nextPassIgnoresBackoff && inBackoff()) {
            schedulePassAfterBackoff()
            again = false
        }
        nextPass = false
        nextPassIgnoresBackoff = false
        passRunning = again
        again
    }

    /** Com [passLock]. */
    private fun inBackoff(): Boolean = failedAt?.let { now() - it < BACKOFF_MS } ?: false

    /** Com [passLock]. */
    private fun schedulePassAfterBackoff() {
        val at = failedAt ?: return
        if (scheduledPass?.isActive == true) return
        scheduledPass = scope.launch {
            delay(at + BACKOFF_MS - now())
            // Cancelado depois do delay (reconexão) ou já substituído: não roda nem mexe no novo.
            val current = synchronized(passLock) {
                (scheduledPass === coroutineContext[Job]).also { if (it) scheduledPass = null }
            }
            // Sem rede (inclusive a que perdeu a validação) só gastaria uma tentativa de cada linha; a
            // reconexão faz a passada.
            if (current && isOnline()) uploadEvents()
        }
    }

    /** `true` se algum envio falhou e gastou tentativa; `null` se a passada não rodou. */
    private suspend fun runPass(): Boolean? {
        // Sem device_id nada sai nem gasta tentativa; a fila só é podada até ele aparecer.
        // deviceIdForFlush: esta passada já drena, o aviso de chegada só enfileiraria outra.
        if (mapper.deviceIdForFlush().isEmpty()) {
            Log.e("TrackerRetry", "device_id indisponível: reenvio da fila adiado.")
            pruneWithoutDeviceId()
            return null
        }
        val identify = checkIdentify()
        val identifyFailedFor = identify.failedFor
        val held = mutableListOf<EventOff>()
        val eventsFailed = checkEvent(identifyFailedFor, held)
        val clicksFailed = checkNotificationRead()
        val heldFailed = identifyFailedFor != null && settleHeld(held, identifyFailedFor)
        val tokenFailed = identify.tokenFailed ?: checkToken()
        return heldFailed || eventsFailed || clicksFailed || tokenFailed
    }

    fun close() {
        scope.cancel()
    }

    // Roda dentro da passada (single-flight): não concorre com o envio da fila.
    private fun pruneWithoutDeviceId() {
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(MAX_QUEUE_AGE_DAYS_WITHOUT_DEVICE_ID)
        val events = trackerOffline.getAllEvents().orEmpty()
        prune(events, "Event", { it.id }) { it.retry >= maxRetry || (parseISO(it.timestamp)?.time ?: cutoff) < cutoff }
        val notifications = trackerOffline.getAllNotificationRead().orEmpty()
        prune(notifications, "NotificationRead", { it.id }) {
            it.retry >= maxRetry || (it.timestamp?.let(::parseISO)?.time ?: cutoff) < cutoff
        }
    }

    private fun <T> prune(rows: List<T>, table: String, id: (T) -> Int, expired: (T) -> Boolean) {
        val (dropped, kept) = rows.partition(expired)
        val excess = kept.sortedBy(id).dropLast(MAX_QUEUE_ROWS_WITHOUT_DEVICE_ID)
        (dropped + excess).forEach { trackerOffline.delete(id(it), table) }
        if (dropped.size + excess.size > 0) {
            Log.w("TrackerRetry", "device_id indisponível: ${dropped.size + excess.size} linha(s) descartada(s) da fila $table.")
        }
    }

    /**
     * @property failedFor id do identify pendente cujo reenvio falhou; `null` se não havia ou se saiu.
     * @property tokenFailed resultado do reenvio do token feito logo após o identify; `null` se não foi
     *   tentado, e aí quem tenta é o checkToken (assim o token sai uma vez só por passada).
     */
    private data class IdentifyPass(val failedFor: String? = null, val tokenFailed: Boolean? = null)

    private suspend fun checkIdentify(): IdentifyPass {
        // Um identify() em andamento grava o novo antes; sem esperar, o reenvio mandaria o antigo.
        tracker.awaitIdentifyPersisted()
        val identifyOff = tracker.readIdentify() ?: return IdentifyPass()
        if (identifyOff.send) return IdentifyPass()
        return try {
            val identify = mapper.fromIdentifyOff(identifyOff)
            val activity = mapper.mapIdentify(identify)
            val request = mapper.buildRequest(identify.id, listOf(activity), null)
            client.activity(request)
            tracker.markIdentifySent(identifyOff)
            if (tracker.idOrNull != identify.id) return IdentifyPass()
            IdentifyPass(tokenFailed = !tracker.registerLastToken(identify.id))
        } catch (e: Exception) {
            Log.d("TrackerRetry", "identify retry failed: ${e.message}")
            IdentifyPass(failedFor = identifyOff.id)
        }
    }

    /**
     * O token só sai com o identify do usuário já aceito; senão quem reenvia é o checkIdentify.
     * `true` se o reenvio falhou: conta como falha da passada, e a espera limita as tentativas.
     */
    private suspend fun checkToken(): Boolean {
        val userId = tracker.awaitId() ?: return false
        val stored = tracker.readIdentify()
        return stored?.id == userId && stored.send && !tracker.registerLastToken(userId)
    }

    /**
     * @param identifyFailedFor dono cujo identify pendente falhou: dos eventos dele, só o recebimento sai
     *   (com o identify embutido); os demais vão para [held].
     */
    private suspend fun checkEvent(identifyFailedFor: String?, held: MutableList<EventOff>): Boolean {
        val events = trackerOffline.getAllEvents() ?: return false

        events.filter { it.retry >= maxRetry }.forEach { trackerOffline.delete(it.id, "Event") }

        // O ingest descarta em silêncio um Receipt sem notification_id: reenviar só gastaria tentativas.
        val (orphanReceipts, live) = events.filter { it.retry < maxRetry }.partition {
            it.action == PUSH_RECEIVE_EVENT &&
                (mapper.customDataFromJson(it.dataJson)?.params?.get("notification_id") as? String).isNullOrEmpty()
        }
        orphanReceipts.forEach {
            val unreadable = !it.dataJson.isNullOrBlank() && mapper.customDataFromJson(it.dataJson) == null
            val reason = if (unreadable) "com dados ilegíveis" else "sem notification id"
            Log.w("TrackerRetry", "Entrega $reason apagada da fila.")
            trackerOffline.delete(it.id, "Event")
        }

        val (anonymous, owned) = live.partition { it.anonymous }
        var failed = anonymous.isNotEmpty() && !sendEventsBatch(anonymous, null)
        // Cada linha sai com o user_id de quando entrou na fila; as anteriores à coluna, com o atual.
        val (withOwner, legacy) = owned.partition { it.userId != null }
        fun sendable(rows: List<EventOff>, owner: String): List<EventOff> {
            if (owner != identifyFailedFor) return rows
            val (receipts, others) = rows.partition { it.action == PUSH_RECEIVE_EVENT }
            held += others
            return receipts
        }
        withOwner.groupBy { it.userId!! }.forEach { (owner, rows) ->
            val batch = sendable(rows, owner)
            if (batch.isNotEmpty() && !sendEventsBatch(batch, owner)) failed = true
        }
        if (legacy.isEmpty()) return failed

        val userId = tracker.awaitId() ?: run {
            Log.e("TrackerRetry", "Antes de enviar um evento é preciso identificar o usuário.")
            return failed
        }
        val batch = sendable(legacy, userId)
        return (batch.isNotEmpty() && !sendEventsBatch(batch, userId)) || failed
    }

    /**
     * Fim da passada para os eventos segurados por [checkEvent]. Identify ainda pendente: gastam uma
     * tentativa, para um identify recusado sempre não prender a fila sem limite; `true` (falha). Se
     * um recebimento do dono levou o identify, saem agora.
     */
    private suspend fun settleHeld(rows: List<EventOff>, owner: String): Boolean {
        val pending = trackerOffline.getIdentify()?.let { it.id == owner && !it.send } == true
        if (pending) {
            rows.forEach { trackerOffline.update(it.id, it.retry + 1, "Event") }
            return true
        }
        return rows.isNotEmpty() && !sendEventsBatch(rows, owner)
    }

    private suspend fun sendEventsBatch(events: List<EventOff>, userId: String?): Boolean {
        val activities = events.map { eventOff ->
            val event = mapper.eventFromOffline(
                eventOff.action,
                eventOff.revenue,
                eventOff.dataJson,
                eventOff.timestamp,
            )
            if (event.action == PUSH_RECEIVE_EVENT) {
                val params = event.data?.params.orEmpty()
                mapper.mapPushReceipt(
                    params["notification_id"] as? String ?: "",
                    params["dispatch_id"] as? String ?: "",
                    params["notification_name"] as? String ?: "",
                    userId ?: tracker.anonymousUserId().orEmpty(),
                    eventOff.activityId,
                    eventOff.timestamp,
                )
            } else {
                mapper.mapTrack(event, eventOff.activityId, eventOff.timestamp)
            }
        }
        return try {
            // Como no envio ao vivo, o recebimento vai com o identify do dono do push.
            tracker.send(userId, activities, null, identifyFirst = events.any { it.action == PUSH_RECEIVE_EVENT })
            events.forEach { trackerOffline.delete(it.id, "Event") }
            true
        } catch (e: Exception) {
            events.forEach { trackerOffline.update(it.id, it.retry + 1, "Event") }
            false
        }
    }

    private suspend fun checkNotificationRead(): Boolean {
        val notifications = trackerOffline.getAllNotificationRead() ?: return false

        notifications.filter { it.retry >= maxRetry }
            .forEach { trackerOffline.delete(it.id, "NotificationRead") }

        // O identifier é o user_id do push: o clique sai com ele, logado ou não.
        val (withOwner, legacy) = notifications.filter { it.retry < maxRetry }.partition { it.identifier.isNotEmpty() }
        var failed = false
        withOwner.groupBy { it.identifier }.forEach { (owner, rows) -> if (!sendNotificationsBatch(rows, owner)) failed = true }
        if (legacy.isEmpty()) return failed

        val userId = tracker.awaitId() ?: run {
            Log.e("TrackerRetry", "Antes de enviar um evento é preciso identificar o usuário.")
            return failed
        }
        return !sendNotificationsBatch(legacy, userId) || failed
    }

    private suspend fun sendNotificationsBatch(notifications: List<NotificationReadOff>, userId: String): Boolean {
        val activities = notifications.map { notif ->
            mapper.mapNotificationClick(
                notif.notificationId,
                notif.identifier,
                notif.activityId,
                notif.data,
                notif.logId,
                notif.notificationName,
                notif.timestamp,
            )
        }
        return try {
            // Sem o identify pendente, como ao vivo e no iOS: o backend já conhece o user_id do push.
            client.activity(mapper.buildRequest(userId, activities, null))
            notifications.forEach { trackerOffline.delete(it.id, "NotificationRead") }
            true
        } catch (e: Exception) {
            notifications.forEach { trackerOffline.update(it.id, it.retry + 1, "NotificationRead") }
            false
        }
    }

    internal companion object {
        const val BACKOFF_MS = 60_000L

        /** Teto por tabela da fila enquanto não há device_id: acima dele saem as linhas mais antigas. */
        const val MAX_QUEUE_ROWS_WITHOUT_DEVICE_ID = 1000

        /** Idade máxima de um evento na fila enquanto não há device_id. */
        const val MAX_QUEUE_AGE_DAYS_WITHOUT_DEVICE_ID = 30L
    }
}
