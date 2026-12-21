package br.com.dito.ditosdk

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import br.com.dito.ditosdk.notification.DitoNotificationAction
import br.com.dito.ditosdk.notification.DitoNotificationOptions
import br.com.dito.ditosdk.notification.DitoRichPushParser
import br.com.dito.ditosdk.notification.inbox.DitoNotificationInfo
import br.com.dito.ditosdk.offline.DitoDatabase
import br.com.dito.ditosdk.service.ActivityMapper
import br.com.dito.ditosdk.service.MobileIngestClient
import br.com.dito.ditosdk.service.MobileIngestClientInterface
import br.com.dito.ditosdk.tracking.AnonymousState
import br.com.dito.ditosdk.tracking.ConnectivityRetryTrigger
import br.com.dito.ditosdk.tracking.ForegroundTrigger
import br.com.dito.ditosdk.tracking.Tracker
import br.com.dito.ditosdk.tracking.TrackerOffline
import br.com.dito.ditosdk.tracking.TrackerRetry
import br.com.dito.ditosdk.utils.DitoSDKUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

enum class DitoOperationStatus {
    SENT,
    SAVED_LOCALLY,
}

/**
 * Ponto de entrada do SDK Dito. Inicialize com [init] antes de chamar métodos de tracking ou notificações.
 *
 * **Autenticação:** no manifest (`<application>`), use `meta-data` com `android:name` `br.com.dito.API_KEY` e,
 * opcionalmente, `br.com.dito.API_SECRET`. Se existirem **ambos** `API_KEY` e `API_SECRET`, o SDK usa o
 * modelo legado (assinatura SHA1). Se existir **apenas** `API_KEY` (sem `API_SECRET`), usa o modelo X-Api-Key;
 * o `Bundle-Id` enviado ao backend é o `packageName` do app. `br.com.dito.HIBRID_MODE` é opcional.
 */
object Dito {

    private lateinit var apiKey: String
    private lateinit var apiSecret: String
    // `"OFF"` é o default documentado de `br.com.dito.HIBRID_MODE`, e o campo tem de valer
    // isso antes de qualquer inicialização. Como `lateinit`, `getHibridMode()` lançava
    // `UninitializedPropertyAccessException` sempre que era lido sem init bem-sucedido — e
    // `NotificationOpenedActivity.getTargetIntent` o lê no caminho do clique, justamente
    // quando o app não conseguiu inicializar. Era um crash no toque da notificação.
    private var hibridMode: String = "OFF"
    private lateinit var tracker: Tracker
    private lateinit var trackerRetry: TrackerRetry
    private var trackerSignature: String? = null
    private var trackerSettings: String? = null
    private var foregroundTrigger: ForegroundTrigger? = null
    private lateinit var applicationContext: Context

    const val DITO_NOTIFICATION_ID = "br.com.dito.ditosdk.DITO_NOTIFICATION_ID"
    const val DITO_NOTIFICATION_REFERENCE = "br.com.dito.ditosdk.DITO_NOTIFICATION_REFERENCE"
    const val DITO_DEEP_LINK = "br.com.dito.ditosdk.DITO_DEEP_LINK"
    const val DITO_USER_ID = "br.com.dito.ditosdk.DITO_USER_ID"

    /**
     * Id do botão tocado, ou string vazia quando o toque foi no corpo da notificação. Chega no
     * Intent que abre o app, junto com [DITO_DEEP_LINK] — o SDK **não** abre link nenhum por conta
     * própria, quem roteia é o app.
     */
    const val DITO_ACTION_ID = "br.com.dito.ditosdk.DITO_ACTION_ID"

    /** Rótulo do botão tocado, ou string vazia para toque no corpo. */
    const val DITO_ACTION_LABEL = "br.com.dito.ditosdk.DITO_ACTION_LABEL"

    /** Custom data da campanha, ainda como string JSON — igual ao extra do broadcast de botão. */
    const val DITO_CUSTOM_DATA = "br.com.dito.ditosdk.DITO_CUSTOM_DATA"

    var options: Options? = null
    var notificationClickListener: ((String) -> Unit)? = null
    var notificationReceivedListener: ((Map<String, String>) -> Unit)? = null

    /**
     * Listener rico de clique: recebe o [NotificationResult] completo, com custom data já decodificada
     * e, quando o clique veio de um botão, `actionId`/`actionLabel`. Disparado junto com
     * [notificationClickListener], que continua recebendo apenas o deeplink.
     */
    var notificationClickDataListener: ((NotificationResult) -> Unit)? = null

    var notificationOptions: DitoNotificationOptions = DitoNotificationOptions()
        private set

    fun setNotificationOptions(options: DitoNotificationOptions) {
        notificationOptions = options
    }

    /**
     * Guarda as [Options] do app **sem apagar** as que já estavam lá quando vem `null`.
     *
     * O SDK se re-inicializa sozinho em quatro pontos (`NotificationOpenedActivity`,
     * `DitoNotificationActionReceiver` e duas vezes em `DitoNotificationHandler`), sempre
     * com `Dito.init(context, null)`. Atribuir `null` nesses pontos destruía a
     * configuração do app host: `debug`, `retry`, `iconNotification`, `contentIntent` e —
     * o pior — o `notificationClickListener`. O caso concreto: o processo morre, o usuário
     * toca na notificação, a `NotificationOpenedActivity` re-inicializa com `null` e aí lê
     * `Dito.notificationClickListener`, que ela mesma acabou de zerar. O clique era
     * registrado no backend e nunca chegava ao app.
     */
    private fun applyOptions(options: Options?) {
        if (options == null) return
        this.options = options
        this.notificationClickListener = options.notificationClickListener
    }

    /**
     * Inicializa o SDK lendo `br.com.dito.API_KEY`, `br.com.dito.API_SECRET` (opcional) e
     * `br.com.dito.HIBRID_MODE` do AndroidManifest do app host.
     *
     * Sem `br.com.dito.API_KEY` no manifest, usa a chave móvel gravada pelo último [init] em código;
     * sem nenhuma das duas, lança [RuntimeException].
     *
     * @param context Contexto da aplicação Android
     * @param options Configurações opcionais do SDK (debug, retry, etc.)
     */
    fun init(context: Context?, options: Options?) {
        applyOptions(options)
        if (context == null) throw RuntimeException("Context is not available")
        this.applicationContext = context.applicationContext
        val meta = context.packageManager
            .getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
            .metaData
        val resolvedApiKey = meta?.getString("br.com.dito.API_KEY", "") ?: ""
        val resolvedApiSecret = meta?.getString("br.com.dito.API_SECRET", "") ?: ""
        val resolvedHibridMode = meta?.getString("br.com.dito.HIBRID_MODE", "OFF") ?: "OFF"
        when {
            resolvedApiKey.isNotEmpty() && resolvedApiSecret.isNotEmpty() ->
                configureTracker(context, options, resolvedApiKey, resolvedApiSecret, resolvedHibridMode)
            resolvedApiKey.isNotEmpty() ->
                configureTrackerXApiKey(context, options, resolvedApiKey, resolvedHibridMode)
            // As bridges (React Native, Flutter) chegam aqui sem chave no manifest: usam a do último init em código.
            !configureFromStoredCredential(context, options) ->
                throw RuntimeException("É preciso configurar API_KEY no AndroidManifest.")
        }
    }

    /**
     * Inicializa o SDK com credenciais passadas em código (ex.: Flutter/React Native).
     * Não exige `meta-data` no manifest para as chaves.
     *
     * Se [apiSecret] for vazio ou omitido, o SDK usa autenticação X-Api-Key com [apiKey] e
     * `context.packageName` como bundle. Caso contrário, usa o modelo legado
     * (`platform_api_key` + `sha1_signature` da secret).
     *
     * No fluxo X-Api-Key, a chave fica gravada no aparelho para o processo aberto por um push com o
     * app fechado, quando o manifest não traz `br.com.dito.API_KEY`; ela não é secreta, vai no APK de
     * quem usa o manifest. No modelo legado, nada que autentique vai para o disco: com o app fechado,
     * o push só inicializa o SDK com a chave no manifest.
     *
     * @param context Contexto da aplicação Android
     * @param apiKey Chave da plataforma ou, no fluxo novo, valor da X-Api-Key
     * @param apiSecret Secret do modelo legado; vazio ou omitido ativa o fluxo X-Api-Key
     * @param options Configurações opcionais do SDK
     */
    fun init(context: Context?, apiKey: String, apiSecret: String = "", options: Options? = null) {
        applyOptions(options)
        if (context == null) throw RuntimeException("Context is not available")
        // Antes de gravar: chave vazia não pode apagar a credencial que já estava no aparelho.
        if (apiKey.isEmpty()) throw RuntimeException("API_KEY é obrigatório.")
        this.applicationContext = context.applicationContext
        val hibridMode = resolveHibridMode(context)
        val credential = StoredCredential.of(apiKey, if (apiSecret.isEmpty()) "" else DitoSDKUtils.SHA1(apiSecret))
        // Gravada antes e no mesmo lock do initInBackground: um init do push que corre junto não monta
        // o Tracker com a chave anterior por cima deste.
        synchronized(this) {
            forgetUserOfPreviousCredential(context, credential)
            DitoCredentialStore.save(context, credential)
            if (apiSecret.isNotEmpty()) {
                configureTracker(context, options, apiKey, apiSecret, hibridMode)
            } else {
                configureTrackerXApiKey(context, options, apiKey, hibridMode)
            }
        }
    }

    /**
     * Init dos pontos que rodam sem o app (push com o app fechado): chave do manifest se houver,
     * senão a última recebida no [init] em código. Sem nenhuma das duas, não inicializa.
     */
    // No mesmo lock do init em código, que grava a credencial antes de montar o Tracker: a lida aqui é
    // sempre a do último init, e um init que chega depois monta o dele por cima.
    @Synchronized
    internal fun initInBackground(context: Context) {
        if (resolveManifestApiKey(context).isNotEmpty()) {
            init(context, null)
            return
        }
        configureFromStoredCredential(context, null)
    }

    /**
     * Apaga a credencial que o [init] em código gravou no aparelho e esquece o usuário e o token
     * confirmados. O SDK já inicializado continua com a credencial em uso; o que muda é o push
     * tocado com o app fechado, que sem chave no manifest deixa de inicializar o SDK.
     *
     * Trocar de marca exige [unregisterDevice] do token antes, ainda com a marca anterior
     * inicializada, esperando o callback antes do [init] com a chave nova, que cancela o envio
     * pendente. O [unregisterDevice] apaga o último token guardado: depois do [identify] na marca
     * nova, o token só volta com [registerDevice]. O [logout] não descadastra o token: sem o
     * [unregisterDevice], o token continua cadastrado na marca anterior.
     *
     * @param context Contexto da aplicação Android
     */
    @Synchronized
    fun clearStoredCredential(context: Context) {
        DitoCredentialStore.clear(context)
        forgetConfirmedUser(context)
    }

    /** Monta o Tracker com a chave móvel do último [init] em código; `false` se ele foi no modelo legado ou não houve. */
    // No mesmo lock do init em código, que grava a credencial antes de montar o Tracker: a lida aqui é
    // sempre a do último init, e um init que chega depois monta o dele por cima.
    @Synchronized
    private fun configureFromStoredCredential(context: Context, options: Options?): Boolean {
        val stored = DitoCredentialStore.load(context)?.takeIf { it.canAuthenticate } ?: return false
        this.applicationContext = context.applicationContext
        configureTrackerXApiKey(context, options, stored.apiKey, resolveHibridMode(context))
        return true
    }

    // O token e o identify confirmados valem para o aparelho inteiro, não por marca: com outra credencial,
    // o mesmo user_id ficaria sem identify e sem token na marca nova.
    private fun forgetUserOfPreviousCredential(context: Context, credential: StoredCredential) {
        val previous = DitoCredentialStore.load(context) ?: return
        if (previous == credential) return
        // Fechado antes: um cadastro da marca anterior ainda em voo não grava por cima do que foi zerado.
        if (::tracker.isInitialized) {
            tracker.close()
            trackerSignature = null
        }
        forgetConfirmedUser(context)
    }

    private fun forgetConfirmedUser(context: Context) {
        AnonymousState(context.applicationContext).apply {
            setConfirmed(null, null)
            identifiedUserId = null
            identifyMark = null
        }
    }

    private fun resolveManifestApiKey(context: Context): String {
        val appInfo = context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        return appInfo.metaData?.getString("br.com.dito.API_KEY", "") ?: ""
    }

    private fun resolveHibridMode(context: Context?): String {
        val appInfo = context?.packageManager?.getApplicationInfo(
            context.packageName,
            PackageManager.GET_META_DATA,
        )
        return appInfo?.metaData?.getString("br.com.dito.HIBRID_MODE", "OFF") ?: "OFF"
    }

    private fun configureTracker(
        context: Context,
        options: Options?,
        apiKey: String,
        apiSecret: String,
        hibridMode: String,
    ) {
        this.apiKey = apiKey
        this.apiSecret = apiSecret
        this.hibridMode = hibridMode
        if (apiKey.isEmpty() || apiSecret.isEmpty()) {
            throw RuntimeException("É preciso configurar API_KEY e API_SECRET no AndroidManifest.")
        }
        val hashedSecret = DitoSDKUtils.SHA1(apiSecret)
        configureTracker(options, "legacy:$apiKey:$hashedSecret:${context.packageName}", apiKey, hashedSecret)
    }

    private fun configureTrackerXApiKey(
        context: Context,
        options: Options?,
        xApiKey: String,
        hibridMode: String,
    ) {
        if (xApiKey.isEmpty()) {
            throw RuntimeException("API_KEY é obrigatório.")
        }
        this.apiKey = xApiKey
        this.apiSecret = ""
        this.hibridMode = hibridMode
        val signature = "x-api-key:$xApiKey:${context.packageName}"
        configureTracker(options, signature, xApiKey, "")
    }

    private fun createClient(options: Options?, apiKey: String, hashedSecret: String): MobileIngestClientInterface =
        if (hashedSecret.isEmpty()) {
            MobileIngestClient.withXApiKey(apiKey, applicationContext.packageName, options?.httpClientBuilder)
        } else {
            MobileIngestClient.withLegacyAuth(
                apiKey,
                hashedSecret,
                applicationContext.packageName,
                options?.httpClientBuilder,
            )
        }

    @Synchronized
    private fun configureTracker(
        options: Options?,
        signature: String,
        apiKey: String,
        hashedSecret: String,
    ) {
        val debug = options?.debug == true
        val retry = options?.retry ?: 5
        val settings = "$retry:$debug:${options?.httpClientBuilder != null}"
        val keepsRunningTracker = options == null || (options.httpClientBuilder == null && settings == trackerSettings)
        if (::tracker.isInitialized && signature == trackerSignature && keepsRunningTracker) {
            trackerRetry.uploadEvents()
            tracker.pingTokenIfStale()
            return
        }
        trackerSignature = null
        if (::tracker.isInitialized) tracker.close()
        val client = createClient(options, apiKey, hashedSecret)
        val mapper = ActivityMapper(applicationContext)
        val trackerOffline = TrackerOffline(applicationContext)
        tracker = Tracker(
            trackerOffline, client, mapper, AnonymousState(applicationContext),
            debug = debug, activeCredential = StoredCredential.of(apiKey, hashedSecret),
        )
        // A passada adiada usa o mesmo critério de rede do gatilho. Atribuído antes do primeiro
        // uploadEvents, que é o que pode chegar a consultá-lo.
        lateinit var connectivityTrigger: ConnectivityRetryTrigger
        trackerRetry = TrackerRetry(
            tracker,
            trackerOffline,
            client,
            mapper,
            retry,
            isOnline = { connectivityTrigger.isOnline() },
        ) { createClient(options, it.apiKey, "") }
        // applicationContext: o callback fica preso no ConnectivityManager até o close e não pode segurar uma Activity.
        connectivityTrigger = ConnectivityRetryTrigger(applicationContext, trackerRetry::uploadEventsOnReconnect)
        tracker.setTrackerRetry(trackerRetry)
        tracker.setConnectivityTrigger(connectivityTrigger)
        trackerRetry.uploadEvents()
        connectivityTrigger.start()
        trackerSignature = signature
        trackerSettings = settings
        tracker.pingTokenIfStale()
        if (foregroundTrigger == null) {
            (applicationContext as? Application)?.let { app ->
                foregroundTrigger = ForegroundTrigger { tracker.pingTokenIfStale() }
                    .also(app::registerActivityLifecycleCallbacks)
            }
        }
    }

    /**
     * Identifica o usuário no CRM Dito com parâmetros individuais.
     *
     * @param id Identificador único do usuário
     * @param name Nome (opcional)
     * @param email E-mail (opcional)
     * @param customData Dados customizados adicionais (opcional)
     */
    fun identify(
        id: String,
        name: String? = null,
        email: String? = null,
        customData: Map<String, Any>? = null,
        callback: ((DitoOperationStatus?, Throwable?) -> Unit)? = null,
    ) {
        tracker.identify(
            Identify(id).apply {
                this.name = name
                this.email = email
                this.data = convertCustomData(customData)
            },
        ) { status, error ->
            callback?.invoke(status?.toDitoOperationStatus(), error)
        }
    }

    private fun Tracker.OperationStatus.toDitoOperationStatus(): DitoOperationStatus {
        return when (this) {
            Tracker.OperationStatus.SENT -> DitoOperationStatus.SENT
            Tracker.OperationStatus.SAVED_LOCALLY -> DitoOperationStatus.SAVED_LOCALLY
        }
    }

    /**
     * Identifica o usuário no CRM Dito com um objeto [Identify].
     *
     * @param identify Objeto com dados do usuário
     * @param callback Callback opcional após a identificação
     * @deprecated Use [identify] com parâmetros nomeados para alinhar ao SDK iOS
     */
    @Deprecated(
        message = "Use identify(id:name:email:customData:) instead for consistency with iOS SDK",
        replaceWith = ReplaceWith("identify(id, identify.name, identify.email, identify.data?.toMap())"),
    )
    fun identify(identify: Identify?, callback: (() -> Unit)?) {
        identify?.let {
            tracker.identify(it) { status, _ ->
                if (status == Tracker.OperationStatus.SENT) callback?.invoke()
            }
        }
    }

    /**
     * Registra um evento no CRM Dito com nome da ação e dados opcionais.
     *
     * @param action Nome da ação do evento
     * @param data Dados adicionais do evento (opcional)
     */
    fun track(
        action: String,
        data: Map<String, Any>? = null,
        callback: ((DitoOperationStatus?, Throwable?) -> Unit)? = null,
    ) {
        tracker.event(
            Event(action).apply { this.data = convertCustomData(data) },
        ) { status, error ->
            callback?.invoke(status?.toDitoOperationStatus(), error)
        }
    }

    /**
     * Registra um evento no CRM Dito com um objeto [Event].
     *
     * @param event Objeto com dados do evento
     * @deprecated Use [track] com ação e mapa de dados para alinhar ao SDK iOS
     */
    @Deprecated(
        message = "Use track(action:data:) instead for consistency with iOS SDK",
        replaceWith = ReplaceWith("track(event.action, event.data?.toMap())"),
    )
    fun track(event: Event?) {
        event?.let { tracker.event(it) }
    }

    /**
     * Registra o token do dispositivo para push (Firebase).
     *
     * @param token Token FCM; se null ou vazio, não envia
     */
    fun registerDevice(
        token: String?,
        callback: ((DitoOperationStatus?, Throwable?) -> Unit)? = null,
    ) {
        if (!token.isNullOrEmpty()) {
            tracker.registerToken(token) { status, error ->
                callback?.invoke(status?.toDitoOperationStatus(), error)
            }
        }
    }

    /**
     * Remove o registro do token de push do dispositivo.
     *
     * @param token Token FCM; se null ou vazio, não envia
     */
    fun unregisterDevice(
        token: String?,
        callback: ((DitoOperationStatus?, Throwable?) -> Unit)? = null,
    ) {
        if (!token.isNullOrEmpty()) {
            tracker.unregisterToken(token) { status, error ->
                callback?.invoke(status?.toDitoOperationStatus(), error)
            }
        }
    }

    fun logout() {
        tracker.logout()
    }

    /**
     * Chamado quando a notificação chega (antes do clique). Envia o evento de leitura da notificação.
     *
     * @param userInfo Mapa com dados da notificação (deve incluir chaves `"notification"` e `"reference"`)
     */
    fun notificationClick(userInfo: Map<String, String>) {
        val data = DitoNotificationHandler.extractReadData(userInfo)
        // `reference` fora da condição: está em retirada dos payloads e a atribuição
        // ancora em `user_id`. Enquanto ele estava aqui, campanha sem o campo não gerava
        // evento nenhum.
        if (data.notificationId.isEmpty() || !::tracker.isInitialized) return
        tracker.notificationClick(
            data.notificationId,
            data.reference,
            data.userId,
            DitoNotificationHandler.extractClickData(userInfo),
            data.logId,
            data.notificationName,
        )
        markInboxAsRead(data.notificationId)
    }

    /**
     * Chamado quando a notificação é lida. Identifica o usuário (se houver `userId`) e traz o evento
     * `receive-android-notification`.
     *
     * @param userInfo Mapa com dados da notificação (deve incluir `"notification"` e `"reference"`)
     */
    fun notificationRead(userInfo: Map<String, String>) {
        val data = DitoNotificationHandler.extractReadData(userInfo)
        // `reference` fora da condição: está em retirada dos payloads e a atribuição
        // ancora em `user_id`. Enquanto ele estava aqui, campanha sem o campo não gerava
        // evento nenhum.
        if (data.notificationId.isEmpty()) return
        processNotificationReceived(data)
    }

    /**
     * Processa a notificação recebida com dados já extraídos.
     *
     * @param data Dados estruturados da notificação
     */
    fun processNotificationReceived(data: NotificationReadData) {
        // Sem init (modo legado com o app fechado e sem chave no manifest) o evento se perde, sem derrubar o app.
        if (!::tracker.isInitialized) return
        DitoNotificationHandler.processReceived(data, tracker)
    }

    /**
     * Chamado quando o usuário clica na notificação. Envia o evento de clique, chama o callback de deeplink
     * e retorna [NotificationResult] com os dados.
     *
     * @param userInfo Mapa com dados (inclua `"notification"`, `"reference"` e, se houver, `"deeplink"`)
     * @param callback Opcional; recebe a URL do deeplink
     * @return [NotificationResult] com id, reference e deepLink
     */
    fun notificationClick(userInfo: Map<String, String>, callback: ((String) -> Unit)? = null): NotificationResult {
        val result = DitoNotificationHandler.handleClick(userInfo, callback, if (::tracker.isInitialized) tracker else null)
        notificationClickDataListener?.invoke(result)
        if (result.notificationId.isNotEmpty()) {
            markInboxAsRead(result.notificationId)
        }
        return result
    }

    /**
     * Marca a notificação como lida no inbox local, fora da thread principal.
     *
     * A exceção é contida de propósito: sem isto, uma falha do Room aqui é uma exceção não tratada
     * dentro de um `launch` — o que no Android derruba o processo. O clique já foi contabilizado
     * antes desta chamada; falhar em marcar como lido não vale a queda do app hospedeiro.
     */
    private fun markInboxAsRead(notificationId: String) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                DitoDatabase.getInstance(applicationContext).ditoNotificationDao()
                    .markAsReadByNotificationId(notificationId)
            } catch (e: Exception) {
                Log.e("Dito", "Falha ao marcar a notificação $notificationId como lida no inbox.", e)
            }
        }
    }

    /**
     * Decodifica `custom_data` (string JSON no data map do push) para um mapa. Payload inválido volta
     * vazio. Útil dentro de [notificationReceivedListener], que recebe o data map cru.
     */
    fun parseNotificationCustomData(userInfo: Map<String, String>): Map<String, String> =
        DitoRichPushParser.parseCustomData(userInfo["custom_data"])

    /**
     * Decodifica `actions` (string JSON no data map do push) para a lista de botões. Payload inválido
     * volta vazio. Útil dentro de [notificationReceivedListener], que recebe o data map cru.
     */
    fun parseNotificationActions(userInfo: Map<String, String>): List<DitoNotificationAction> =
        DitoRichPushParser.parseActions(userInfo["actions"])

    /**
     * Dados de uma notificação recebida/lida para processamento pelo SDK.
     */
    data class NotificationReadData(
        val notificationId: String,
        val reference: String,
        val logId: String,
        val notificationName: String,
        val userId: String,
    )

    suspend fun getNotifications(): List<DitoNotificationInfo> =
        DitoDatabase.getInstance(applicationContext).ditoNotificationDao().getAll().map { record ->
            DitoNotificationInfo(
                id = record.id,
                notificationId = record.notificationId,
                reference = record.reference,
                title = record.title,
                message = record.message,
                link = record.link,
                receivedAt = record.receivedAt,
                isRead = record.isRead,
                image = record.image,
                customData = DitoRichPushParser.parseCustomData(record.customData),
            )
        }

    suspend fun markNotificationAsRead(id: String) {
        DitoDatabase.getInstance(applicationContext).ditoNotificationDao().markAsRead(id)
    }

    // Com o Tracker já montado: quem vê `true` pode chamar o tracker sem pegar o lateinit vazio.
    @Synchronized
    internal fun isInitialized(): Boolean =
        ::apiKey.isInitialized && apiKey.isNotEmpty() && ::apiSecret.isInitialized && ::tracker.isInitialized

    /**
     * Retorna o valor de `br.com.dito.HIBRID_MODE` usado na inicialização (default `"OFF"`).
     */
    fun getHibridMode(): String = hibridMode

    private fun convertCustomData(customData: Map<String, Any>?): CustomData? {
        if (customData == null) return null
        return CustomData().apply {
            customData.forEach { (key, value) ->
                when (value) {
                    is String -> add(key, value)
                    is Int -> add(key, value)
                    is Double -> add(key, value)
                    is Boolean -> add(key, value)
                    else -> params[key] = value
                }
            }
        }
    }
}
