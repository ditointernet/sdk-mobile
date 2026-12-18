package br.com.dito.ditosdk.tracking

import android.content.Context

internal class AnonymousState(context: Context) {
    private val prefs = context.getSharedPreferences("dito-anonymous", Context.MODE_PRIVATE)

    var identifyMark: String?
        get() = prefs.getString(KEY_IDENTIFY_MARK, null)
        set(value) = prefs.edit().putString(KEY_IDENTIFY_MARK, value).apply()

    var lastToken: String?
        get() = prefs.getString(KEY_LAST_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_LAST_TOKEN, value).apply()

    // Usuário cujo identify o backend já recebeu: só ele é dono das linhas de track na fila. Não é o
    // confirmedUserId, que só existe depois do register de token (app sem push nunca teria dono).
    var identifiedUserId: String?
        get() = prefs.getString(KEY_IDENTIFIED_USER_ID, null)
        set(value) = prefs.edit().putString(KEY_IDENTIFIED_USER_ID, value).apply()

    // null com confirmedToken preenchido: token confirmado no aparelho anônimo.
    val confirmedUserId: String? get() = prefs.getString(KEY_CONFIRMED_USER_ID, null)

    val confirmedToken: String? get() = prefs.getString(KEY_CONFIRMED_TOKEN, null)

    // Epoch ms do último register/ping confirmado; 0 na confirmação de antes desta chave existir.
    val confirmedAt: Long get() = prefs.getLong(KEY_LAST_REGISTERED_AT, 0L)

    fun setConfirmed(userId: String?, token: String?, at: Long = 0L) {
        prefs.edit()
            .putString(KEY_CONFIRMED_USER_ID, userId)
            .putString(KEY_CONFIRMED_TOKEN, token)
            .putLong(KEY_LAST_REGISTERED_AT, at)
            .apply()
    }

    private companion object {
        const val KEY_IDENTIFY_MARK = "anonymous_identify_mark"
        const val KEY_LAST_TOKEN = "last_push_token"
        const val KEY_CONFIRMED_USER_ID = "confirmed_register_user_id"
        const val KEY_CONFIRMED_TOKEN = "confirmed_register_token"
        const val KEY_IDENTIFIED_USER_ID = "identified_user_id"
        const val KEY_LAST_REGISTERED_AT = "last_registered_at"
    }
}
