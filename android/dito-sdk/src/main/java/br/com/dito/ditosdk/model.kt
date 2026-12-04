package br.com.dito.ditosdk

import android.content.Intent
import androidx.annotation.IdRes
import br.com.dito.ditosdk.utils.formatToISO
import java.util.Date
import okhttp3.OkHttpClient

data class Options(
    val retry: Int = 5,
    val httpClientBuilder: (OkHttpClient.Builder.() -> Unit)? = null,
) {
    var contentIntent: Intent? = null
    var notificationClickListener: ((String) -> Unit)? = null

    @Deprecated(
        message = "Use Dito.setNotificationOptions(DitoNotificationOptions(smallIconResId = ...)) instead",
        replaceWith = ReplaceWith(
            expression = "Dito.setNotificationOptions(DitoNotificationOptions(smallIconResId = iconNotification))",
            imports = [
                "br.com.dito.ditosdk.Dito",
                "br.com.dito.ditosdk.notification.DitoNotificationOptions",
            ]
        )
    )
    @IdRes
    var iconNotification: Int? = null
    var debug: Boolean = false
}

data class Identify(val id: String) {
    var name: String? = null
    var email: String? = null
    var gender: String? = null
    var location: String? = null
    var birthday: String? = null
    var createdAt: String? = Date().formatToISO()
    var data: CustomData? = null
}

data class Event(val action: String, val revenue: Double? = null) {
    // Como no iOS: null é preenchido com a hora do track(), sem alterar este objeto (o app pode reusá-lo).
    var createdAt: String? = null
    var data: CustomData? = null
}

internal data class EventOff(
    val id: Int,
    val activityId: String,
    val action: String,
    val revenue: Float?,
    val dataJson: String?,
    val timestamp: String,
    val retry: Int,
    val anonymous: Boolean = false,
    val userId: String? = null,
    /** Chave com que a linha entrou na fila; nula nas gravadas antes da migração 7→8, que são da chave ativa. */
    val credential: StoredCredential? = null,
    /** Hora, em epoch ms, em que a linha entrou na fila; nula nas gravadas antes da migração 7→8. */
    val queuedAt: Long? = null,
)

internal data class IdentifyOff(
    val id: String,
    val name: String?,
    val email: String?,
    val gender: String?,
    val birthday: String?,
    val location: String?,
    val customDataJson: String?,
    val send: Boolean,
    /** Chave com que o identify foi gravado; nulo nos gravados antes da migração 7→8, que são da chave ativa. */
    val credential: StoredCredential? = null,
)

internal data class NotificationReadOff(
    val id: Int,
    val activityId: String,
    val notificationId: String,
    val identifier: String,
    val retry: Int,
    /** `action_id` / `action_label` do clique, quando foi num botão. */
    val data: Map<String, String> = emptyMap(),
    val logId: String = "",
    val notificationName: String = "",
    val timestamp: String? = null,
    /** Chave com que a linha entrou na fila; nula nas gravadas antes da migração 7→8, que são da chave ativa. */
    val credential: StoredCredential? = null,
)

data class NotificationResult(
    val notificationId: String,
    val reference: String,
    val deepLink: String,
    /** Id do botão tocado; vazio quando o clique foi no corpo da notificação. */
    val actionId: String = "",
    /** Label do botão tocado; vazio quando o clique foi no corpo da notificação. */
    val actionLabel: String = "",
    /** Custom data da campanha já decodificada; vazia quando a campanha não tem custom data. */
    val customData: Map<String, String> = emptyMap(),
    /** `user_id` do push, o usuário para quem a campanha foi enviada; vazio quando o push não tem. */
    val userId: String = "",
    /** `log_id` do disparo; vazio quando o push não tem. */
    val logId: String = "",
    /** `notification_name` da campanha; vazio quando o push não tem. */
    val notificationName: String = "",
) {
    // Assinatura pública anterior, mantida para quem compilou contra o AAR antigo (sem NoSuchMethodError).
    constructor(
        notificationId: String,
        reference: String,
        deepLink: String,
        actionId: String,
        actionLabel: String,
        customData: Map<String, String>,
    ) : this(
        notificationId, reference, deepLink, actionId, actionLabel, customData,
        userId = "", logId = "", notificationName = "",
    )
}
