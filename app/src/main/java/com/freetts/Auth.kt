package com.freetts

import android.content.Context
import android.content.SharedPreferences

/**
 * Holds the signed-in JWT and is read by both the API client (OkHttp header) and
 * the player (ExoPlayer stream header). Persisted so login survives app restarts.
 */
object Auth {
    private const val PREFS = "freetts"
    private const val KEY_TOKEN = "token"
    private const val KEY_EMAIL = "email"
    private const val KEY_URL = "base_url"

    @Volatile var token: String? = null
        private set
    @Volatile var email: String? = null
        private set

    private var prefs: SharedPreferences? = null

    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        token = p.getString(KEY_TOKEN, null)
        email = p.getString(KEY_EMAIL, null)
    }

    val isLoggedIn: Boolean get() = !token.isNullOrBlank()

    fun saveLogin(token: String, email: String) {
        this.token = token
        this.email = email
        prefs?.edit()?.putString(KEY_TOKEN, token)?.putString(KEY_EMAIL, email)?.apply()
    }

    fun logout() {
        token = null
        email = null
        prefs?.edit()?.remove(KEY_TOKEN)?.remove(KEY_EMAIL)?.apply()
    }

    fun savedBaseUrl(default: String): String = prefs?.getString(KEY_URL, default) ?: default
    fun saveBaseUrl(url: String) {
        prefs?.edit()?.putString(KEY_URL, url)?.apply()
    }
}
