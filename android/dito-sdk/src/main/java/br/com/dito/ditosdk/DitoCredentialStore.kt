package br.com.dito.ditosdk

import android.content.Context
import br.com.dito.ditosdk.utils.DitoSDKUtils

/**
 * Credencial como vai para o disco: a chave e, no modo antigo, a impressão digital do secret (SHA1 do
 * hash que autentica), que identifica a credencial sem autenticar. Vazia no modo chave móvel.
 */
internal data class StoredCredential(val apiKey: String, val secretFingerprint: String) {
    /** No modo chave móvel a chave basta para autenticar; no antigo, não há como montar o cliente do disco. */
    val canAuthenticate: Boolean get() = secretFingerprint.isEmpty()

    companion object {
        fun of(apiKey: String, hashedSecret: String): StoredCredential =
            StoredCredential(apiKey, if (hashedSecret.isEmpty()) "" else DitoSDKUtils.SHA1(hashedSecret))
    }
}

internal object DitoCredentialStore {
    internal const val PREFERENCES_NAME = "br.com.dito.ditosdk.credential"
    private const val KEY_API_KEY = "api_key"
    private const val KEY_SECRET_FINGERPRINT = "secret_fingerprint"

    fun save(context: Context, credential: StoredCredential) {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE).edit()
            .clear()
            .putString(KEY_API_KEY, credential.apiKey)
            .putString(KEY_SECRET_FINGERPRINT, credential.secretFingerprint)
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun load(context: Context): StoredCredential? {
        val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        val apiKey = preferences.getString(KEY_API_KEY, null)
        if (apiKey.isNullOrEmpty()) return null
        return StoredCredential(apiKey, preferences.getString(KEY_SECRET_FINGERPRINT, null).orEmpty())
    }
}
