package br.com.dito.ditosdk

import android.content.Context

internal data class StoredCredential(val apiKey: String, val hashedSecret: String)

internal object DitoCredentialStore {
    internal const val PREFERENCES_NAME = "br.com.dito.ditosdk.credential"
    private const val KEY_API_KEY = "api_key"
    private const val KEY_HASHED_SECRET = "hashed_secret"

    fun save(context: Context, credential: StoredCredential) {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_API_KEY, credential.apiKey)
            .putString(KEY_HASHED_SECRET, credential.hashedSecret)
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun load(context: Context): StoredCredential? {
        val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        val apiKey = preferences.getString(KEY_API_KEY, null)
        if (apiKey.isNullOrEmpty()) return null
        return StoredCredential(apiKey, preferences.getString(KEY_HASHED_SECRET, null).orEmpty())
    }
}
