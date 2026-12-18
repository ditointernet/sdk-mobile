package br.com.dito.ditosdk.tracking

import android.util.Log
import br.com.dito.ditosdk.BuildConfig
import br.com.dito.ditosdk.CustomData
import br.com.dito.ditosdk.Dito
import br.com.dito.ditosdk.Event
import br.com.dito.ditosdk.Identify
import br.com.dito.ditosdk.IdentifyOff
import br.com.dito.ditosdk.StoredCredential
import br.com.dito.ditosdk.service.ActivityMapper
import br.com.dito.ditosdk.service.MobileIngestClientInterface
import br.com.dito.ditosdk.utils.formatToISOMillis
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mobileingest.v1.Api
import java.security.MessageDigest
import java.util.Date
import java.util.UUID

internal const val PUSH_RECEIVE_EVENT = "receive-android-notification"
internal const val TOKEN_PING_INTERVAL_MS = 7 * 24 * 60 * 60 * 1000L

internal class Tracker(
    private val trackerOffline: TrackerOffline,
    private val client: MobileIngestClientInterface,
    private val mapper: ActivityMapper,
    private val anonymousState: AnonymousState,
    private val debug: Boolean = false,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
    /** Chave que o client deste Tracker usa, do manifest ou do código. Vai em cada linha que entra na fila. */
    private val activeCredential: StoredCredential? = null,
    private val now: () -> Long = System::currentTimeMillis,
) {

    @Volatile
    var id: String? = null
    private var trackerRetry: TrackerRetry? = null
    private var connectivityTrigger: ConnectivityRetryTrigger? = null

    // Declarados antes de identifyLoad: o load pode rodar em outra thread ainda durante o init.
    private val idLock = Any()
    private var loggedOut = false
    private var logouts = 0

    // Fechado na troca de credencial: o que ainda estiver em voo não grava estado da marca anterior.
    private var closed = false

    // Cada identify()/logout() é uma geração: só a mais nova grava o identify no disco.
    private var generation = 0

    // Completa quando o identify mais novo já está no disco; o send() espera para não carregar um antigo.
    private var identifyPersisted = CompletableDeferred(Unit)

    private val anonymousSend = Mutex()
    private val identifyDisk = Mutex()
    private val tokenState = Mutex()
    // O registro do token e o reenvio dele no retry saem um de cada vez: o segundo já vê o token confirmado.
    private val tokenNetwork = Mutex()

    /**
     * Carregamento do identify persistido, exposto como [Job] para que quem depende do `id` possa
     * esperá-lo. No cold start o flush da fila offline corre em paralelo com este carregamento: sem
     * poder esperar, ele lia `id == null` e voltava sem drenar nada — justamente no ciclo do push,
     * que é quando a fila mais importa.
     */
    private val identifyLoad: Job = loadIdentify()

    val idOrNull: String? get() = id

    fun setTrackerRetry(retry: TrackerRetry) {
        this.trackerRetry = retry
    }

    fun setConnectivityTrigger(trigger: ConnectivityRetryTrigger) {
        this.connectivityTrigger = trigger
    }

    fun close() {
        synchronized(idLock) { closed = true }
        connectivityTrigger?.close()
        trackerRetry?.close()
        scope.cancel()
    }

    private fun loadIdentify(): Job = scope.launch {
        // Identify gravado com outra chave é de outra marca: o usuário dele não vale aqui, e a fila sem dono
        // desta chave espera um identify nela. Ele fica no disco para quando aquela chave voltar.
        val stored = trackerOffline.getIdentify()?.takeIf { it.id.isNotBlank() && !isOtherKey(it.credential) }
            ?: return@launch
        // Um `identify()` ou `logout()` concorrente é mais novo que o disco: não sobrescreve.
        synchronized(idLock) {
            if (id == null && !loggedOut) id = stored.id
            // Identify já enviado no disco (inclusive de quem atualiza da 3.8.0): o backend conhece o usuário.
            // Vale também com um identify() do mesmo usuário feito antes deste carregamento.
            if (stored.send && !closed && !loggedOut && id == stored.id && anonymousState.identifiedUserId == null) {
                anonymousState.identifiedUserId = stored.id
            }
        }
    }

    /**
     * `id` depois de garantido o carregamento do identify persistido. Qualquer caminho que possa
     * rodar no arranque do processo deve usar isto, e não [idOrNull].
     */
    internal suspend fun awaitId(): String? {
        identifyLoad.join()
        return id
    }

    enum class OperationStatus {
        SENT,
        SAVED_LOCALLY,
    }

    fun identify(identify: Identify, callback: ((OperationStatus?, Throwable?) -> Unit)?) {
        if (identify.id.isBlank()) {
            val error = IllegalArgumentException("O id do identify não pode ser vazio.")
            Log.e("Tracker", error.message ?: "")
            callback?.invoke(null, error)
            return
        }
        val (gen, persisted) = synchronized(idLock) {
            id = identify.id
            // Outro usuário: as linhas da fila só voltam a ter dono quando o identify dele sair.
            if (anonymousState.identifiedUserId != identify.id) anonymousState.identifiedUserId = null
            identifyPersisted = CompletableDeferred()
            ++generation to identifyPersisted
        }
        scope.launch {
            if (debug) Log.d("Tracker", "begin identify user: ${identify.id}")
            // Gravado antes do request: um send() deste usuário durante o request leva este identify, e
            // não um antigo pendente no disco (que, chegando depois, sobrescreveria o perfil).
            try {
                // O carregamento lê o disco antes: senão este send = false apagaria o identify já enviado.
                identifyLoad.join()
                persistIfCurrent(identify, gen, send = false)
            } finally {
                persisted.complete(Unit)
            }
            // Se o device_id aparecer agora, a fila só drena depois deste request, não em paralelo.
            val deviceIdArrived = mapper.claimDeviceIdArrival()
            val activity = mapper.mapIdentify(identify)
            try {
                client.activity(mapper.buildRequest(identify.id, listOf(activity), null))
                markIdentified(identify.id)
                val current = persistIfCurrent(identify, gen, send = true)
                callback?.invoke(OperationStatus.SENT, null)
                if (current) registerLastToken(identify.id)
                if (current || deviceIdArrived) trackerRetry?.uploadEventsAfterLiveSuccess()
            } catch (e: Exception) {
                if (debug) Log.d("Tracker", "identify error: $e", e)
                persistIfCurrent(identify, gen, send = false)
                callback?.invoke(null, e)
                if (deviceIdArrived) trackerRetry?.uploadEvents()
            }
        }
    }

    // Um logout() ou outro identify(), mesmo do mesmo usuário, durante o request não pode ter o disco
    // sobrescrito por este identify.
    private suspend fun persistIfCurrent(identify: Identify, gen: Int, send: Boolean): Boolean = identifyDisk.withLock {
        synchronized(idLock) { generation == gen }.also { if (it) trackerOffline.identify(identify, send, activeCredential) }
    }

    fun event(event: Event, callback: ((OperationStatus?, Throwable?) -> Unit)? = null) {
        val at = event.createdAt ?: Date().formatToISOMillis()
        scope.launch {
            val activityId = UUID.randomUUID().toString()
            identifyLoad.join()
            // Dono da linha na fila só se o backend já conhece o usuário (como no iOS): um identify pendente
            // trocado por outro ou apagado no logout deixaria um track sem identify. Sem dono, sai com o atual.
            val (userId, owner) = synchronized(idLock) { id to id?.takeIf { it == anonymousState.identifiedUserId } }
            val activity = mapper.mapTrack(event, activityId, at)
            try {
                send(userId, listOf(activity), null)
                callback?.invoke(OperationStatus.SENT, null)
                trackerRetry?.uploadEventsAfterLiveSuccess()
            } catch (e: Exception) {
                handleEventError(e, event, activityId, at, userId, owner)
                callback?.invoke(OperationStatus.SAVED_LOCALLY, null)
            }
        }
    }

    private fun handleEventError(exception: Exception, event: Event, activityId: String, at: String, userId: String?, owner: String?) {
        if (exception is UninitializedPropertyAccessException) {
            Log.e("Tracker", "Antes de enviar um evento é preciso identificar o usuário.")
        }
        trackerOffline.event(event, activityId, at, anonymous = userId == null, userId = owner, credential = activeCredential)
    }

    /**
     * @param identifyFirst sem identify pendente deste usuário, manda antes um identify só com o id.
     * @param otherKeyClient client de uma linha da fila gravada com outra chave: o identify pendente e
     *   a marca do identify anônimo no aparelho são da chave ativa e não vão com ela.
     */
    internal suspend fun send(
        userId: String?,
        activities: List<Api.Activity>,
        token: String?,
        identifyFirst: Boolean = false,
        otherKeyClient: MobileIngestClientInterface? = null,
    ) {
        if (otherKeyClient != null) {
            sendWithOtherKey(otherKeyClient, userId, activities, token, identifyFirst)
            return
        }
        if (userId == null) {
            sendAnonymous(activities, token)
            return
        }
        // Identify deste usuário ainda não enviado vai antes, no mesmo request: o backend não pode
        // receber atividade de um user_id que ainda não conhece. O de outra chave espera ela voltar.
        awaitIdentifyPersisted()
        val pending = readIdentify()?.takeIf { it.id == userId && !it.send && !isOtherKey(it.credential) }
        if (pending == null) {
            val all = if (identifyFirst) listOf(mapper.mapIdentify(Identify(userId))) + activities else activities
            client.activity(mapper.buildRequest(userId, all, token))
            return
        }
        val identify = mapper.mapIdentify(mapper.fromIdentifyOff(pending))
        client.activity(mapper.buildRequest(userId, listOf(identify) + activities, token))
        markIdentifySent(pending)
        // Como no reenvio do identify pela fila. Register, ping ou unregister neste request seguram o
        // tokenNetwork (não reentrante); token trocado no meio sai pelo próprio registerToken e
        // um login no meio, pelo identify().
        if (id == userId && activities.none { it.hasTokenRegister() || it.hasTokenPing() || it.hasTokenUnregister() }) registerLastToken(userId)
    }

    private suspend fun sendWithOtherKey(
        client: MobileIngestClientInterface,
        userId: String?,
        activities: List<Api.Activity>,
        token: String?,
        identifyFirst: Boolean,
    ) {
        val identify = when {
            userId == null -> mapper.mapAnonymousIdentify()
            identifyFirst -> mapper.mapIdentify(Identify(userId))
            else -> null
        }
        client.activity(mapper.buildRequest(userId.orEmpty(), listOfNotNull(identify) + activities, token))
    }

    /** Linha da fila ou identify gravado com uma chave que não é a deste Tracker. */
    internal fun isOtherKey(credential: StoredCredential?): Boolean =
        credential != null && credential != activeCredential

    /** Espera o identify mais novo chegar ao disco: quem lê o pendente antes disso pode pegar um antigo. */
    internal suspend fun awaitIdentifyPersisted() = synchronized(idLock) { identifyPersisted }.await()

    internal suspend fun readIdentify(): IdentifyOff? = identifyDisk.withLock { trackerOffline.getIdentify() }

    /** Marca como enviado só se o disco ainda tem a linha que saiu: um identify gravado no meio continua pendente. */
    internal suspend fun markIdentifySent(sent: IdentifyOff) {
        markIdentified(sent.id)
        identifyDisk.withLock { if (trackerOffline.getIdentify() == sent) trackerOffline.updateIdentify(sent.id, true) }
    }

    // Só se ainda é o usuário atual: um identify() de outro ou um logout() no meio do request vale mais.
    private fun markIdentified(userId: String) = synchronized(idLock) {
        if (!closed && id == userId) anonymousState.identifiedUserId = userId
    }

    // user_id "" vai com o device_id: é por ele que o backend resolve o usuário.
    private suspend fun sendAnonymous(activities: List<Api.Activity>, token: String?) {
        val mark = "${mapper.requireDeviceId()}|${BuildConfig.DITO_SDK_VERSION}"
        if (anonymousState.identifyMark == mark) {
            client.activity(mapper.buildRequest("", activities, token))
            return
        }
        anonymousSend.withLock {
            val withIdentify = anonymousState.identifyMark != mark
            val all = if (withIdentify) listOf(mapper.mapAnonymousIdentify()) + activities else activities
            client.activity(mapper.buildRequest("", all, token))
            if (withIdentify) synchronized(idLock) { if (!closed) anonymousState.identifyMark = mark }
        }
    }

    // Token já confirmado para o usuário (null = anônimo) não vai como register: o register gera outro
    // "assinou-mobile-push" no perfil. Só sai, como ping, depois de [TOKEN_PING_INTERVAL_MS].
    private suspend fun registerFor(userId: String?, token: String) = tokenNetwork.withLock {
        if (isConfirmed(userId, token)) pingIfStale(userId, token) else sendToken(userId, token, mapper.mapTokenRegister(token))
    }

    /** Ping do token confirmado há mais de [TOKEN_PING_INTERVAL_MS]. Falha não vai para a fila: tenta no próximo gatilho. */
    fun pingTokenIfStale() {
        scope.launch {
            try {
                identifyLoad.join()
                tokenNetwork.withLock {
                    val userId = id
                    val token = anonymousState.lastToken ?: return@launch
                    if (isConfirmed(userId, token)) pingIfStale(userId, token)
                }
            } catch (e: Exception) {
                Log.e("Tracker", "Falha ao renovar o token.", e)
            }
        }
    }

    private fun isConfirmed(userId: String?, token: String) =
        anonymousState.confirmedUserId == userId && anonymousState.confirmedToken == token

    // Só com o tokenNetwork.
    private suspend fun pingIfStale(userId: String?, token: String) {
        val confirmedAt = anonymousState.confirmedAt
        // Data no futuro: o relógio voltou; sem isto o ping travaria até alcançá-la.
        val fresh = confirmedAt <= now() && now() - confirmedAt <= TOKEN_PING_INTERVAL_MS
        if (!fresh) sendToken(userId, token, mapper.mapTokenPing(token))
    }

    // Só com o tokenNetwork.
    private suspend fun sendToken(userId: String?, token: String, activity: Api.Activity) {
        val session = synchronized(idLock) { logouts }
        send(userId, listOf(activity), token)
        // Um unregisterToken() ou logout() concorrente não pode ser desfeito pela confirmação.
        tokenState.withLock {
            synchronized(idLock) {
                if (!closed && logouts == session && id == userId && anonymousState.lastToken == token) {
                    anonymousState.setConfirmed(userId, token, now())
                }
            }
        }
    }

    /** `false` se o token pendente não saiu: a fila conta como falha da passada e respeita a espera. */
    internal suspend fun registerLastToken(userId: String): Boolean {
        val token = anonymousState.lastToken ?: return true
        val confirmed = synchronized(idLock) {
            anonymousState.confirmedUserId == userId && anonymousState.confirmedToken == token
        }
        if (confirmed) return true
        return try {
            registerFor(userId, token)
            true
        } catch (e: Exception) {
            Log.e("Tracker", "Falha ao reenviar o token.", e)
            false
        }
    }

    fun registerToken(token: String, callback: ((OperationStatus?, Throwable?) -> Unit)? = null) {
        scope.launch {
            try {
                val userId = awaitId()
                anonymousState.lastToken = token
                try {
                    registerFor(userId, token)
                } finally {
                    // Um identify() que terminou antes de lastToken ser gravado não reenviou este token.
                    if (userId == null) id?.let { registerLastToken(it) }
                }
                callback?.invoke(OperationStatus.SENT, null)
            } catch (e: Exception) {
                if (debug) Log.d("Tracker", "registerToken error: $e", e)
                callback?.invoke(null, e)
                // O token que falhou sai na próxima passada da fila.
                trackerRetry?.uploadEvents()
            }
        }
    }

    fun unregisterToken(token: String, callback: ((OperationStatus?, Throwable?) -> Unit)? = null) {
        scope.launch {
            try {
                val userId = awaitId()
                mapper.requireDeviceId()
                // No tokenNetwork: um ping em voo chega antes deste unregister e não reativa o token.
                tokenNetwork.withLock {
                    tokenState.withLock {
                        if (anonymousState.lastToken == token) anonymousState.lastToken = null
                        if (anonymousState.confirmedToken == token) anonymousState.setConfirmed(null, null)
                    }
                    send(userId, listOf(mapper.mapTokenUnregister(token)), token)
                }
                callback?.invoke(OperationStatus.SENT, null)
            } catch (e: Exception) {
                Log.e("Tracker", e.message, e)
                callback?.invoke(null, e)
            }
        }
    }

    fun logout() {
        synchronized(idLock) {
            loggedOut = true
            logouts++
            generation++
            id = null
            // Como no iOS: o próximo login reenvia o token.
            anonymousState.setConfirmed(null, null)
            anonymousState.identifiedUserId = null
        }
        scope.launch {
            // Um identify() do mesmo usuário feito depois deste logout já está no disco: não apagar.
            identifyDisk.withLock {
                if (id == null || trackerOffline.getIdentify()?.id != id) trackerOffline.deleteIdentify()
            }
        }
    }

    /** Usa o user_id do payload só neste request: o push não identifica o aparelho. */
    fun notificationReceived(data: Dito.NotificationReadData) {
        val receivedAt = Date().formatToISOMillis()
        scope.launch {
            if (data.userId.isEmpty()) return@launch
            // O ingest descarta em silêncio um Receipt sem notification_id.
            if (data.notificationId.isEmpty()) {
                Log.w("Tracker", "Entrega sem notification id descartada.")
                return@launch
            }
            val identifyActivity = mapper.mapIdentify(Identify(data.userId))
            val trackEvent = Event(PUSH_RECEIVE_EVENT).apply {
                this.data = CustomData().apply {
                    params["dispatch_id"] = data.logId
                    params["notification_id"] = data.notificationId
                    params["notification_name"] = data.notificationName
                }
            }
            val activityId = UUID.randomUUID().toString()
            val receipt = mapper.mapPushReceipt(
                data.notificationId,
                data.logId,
                data.notificationName,
                data.userId,
                activityId,
                receivedAt,
            )
            try {
                client.activity(mapper.buildRequest(data.userId, listOf(identifyActivity, receipt), null))
                trackerRetry?.uploadEventsAfterLiveSuccess()
            } catch (e: Exception) {
                // Sem isto, uma entrega perdida era indistinguível de uma entrega bem-sucedida: sem
                // log, sem fila, sem rastro. A linha leva a hora da entrega, não a do retry.
                Log.e("Tracker", "Falha ao enviar a entrega da notificação ${data.notificationId}.", e)
                // Push do aparelho anônimo volta pelo caminho anônimo (user_id vazio + identify anônimo).
                if (data.userId.equals(anonymousUserId(), ignoreCase = true)) {
                    trackerOffline.event(trackEvent, activityId, receivedAt, anonymous = true, credential = activeCredential)
                } else {
                    trackerOffline.event(trackEvent, activityId, receivedAt, userId = data.userId, credential = activeCredential)
                }
            }
        }
    }

    // Mesmo user_id que o backend deriva do device_id para o aparelho anônimo.
    internal fun anonymousUserId(): String? {
        if (mapper.deviceId.isEmpty()) return null
        val digest = MessageDigest.getInstance("SHA-1").digest(mapper.deviceId.trim().lowercase().toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * @param data Custom data extra do clique (ex.: `action_id`/`action_label` de um botão).
     *   Persistido junto do clique na fila offline, então a atribuição de qual botão foi tocado
     *   sobrevive ao reenvio.
     */
    fun notificationClick(
        notificationId: String,
        notificationReference: String,
        userId: String,
        data: Map<String, String> = emptyMap(),
        logId: String = "",
        notificationName: String = "",
    ) {
        // Hora do clique, não a de depois do timeout do envio ao vivo.
        val clickedAt = Date().formatToISOMillis()
        scope.launch {
            if (userId.isEmpty() || notificationId.isEmpty()) return@launch
            val activityId = UUID.randomUUID().toString()
            val activity = mapper.mapNotificationClick(notificationId, userId, activityId, data, logId, notificationName, clickedAt)
            try {
                client.activity(mapper.buildRequest(userId, listOf(activity), null))
                trackerRetry?.uploadEventsAfterLiveSuccess()
            } catch (e: Exception) {
                Log.e("Tracker", "Falha ao enviar o clique da notificação $notificationId; enfileirado para retry.", e)
                trackerOffline.notificationRead(
                    activityId, notificationId, userId, clickedAt, data, logId, notificationName, activeCredential,
                )
            }
        }
    }
}
