package com.woka.waserver.data

import android.content.Context
import android.content.SharedPreferences

enum class TunnelMode(val prefValue: String) {
    QUICK("quick"),
    PERMANENT("permanent");

    companion object {
        fun fromPrefValue(value: String?): TunnelMode {
            return entries.firstOrNull { it.prefValue == value } ?: QUICK
        }
    }
}

class AppPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getPin(): String {
        return prefs.getString(KEY_NOKIA_PIN, DEFAULT_PIN)?.takeIf { isValidPin(it) } ?: DEFAULT_PIN
    }

    fun savePin(pin: String) {
        prefs.edit().putString(KEY_NOKIA_PIN, pin.trim()).apply()
    }

    fun getPhoneNumber(): String {
        return prefs.getString(KEY_PHONE_NUMBER, "") ?: ""
    }

    fun savePhoneNumber(phone: String) {
        prefs.edit().putString(KEY_PHONE_NUMBER, phone.trim()).apply()
    }

    fun getTunnelMode(): TunnelMode {
        return TunnelMode.fromPrefValue(prefs.getString(KEY_TUNNEL_MODE, TunnelMode.QUICK.prefValue))
    }

    fun saveTunnelMode(mode: TunnelMode) {
        prefs.edit().putString(KEY_TUNNEL_MODE, mode.prefValue).apply()
    }

    fun getTunnelToken(): String {
        return (prefs.getString(KEY_TUNNEL_TOKEN, "") ?: "").filterNot { it.isWhitespace() }
    }

    fun saveTunnelToken(token: String) {
        prefs.edit().putString(KEY_TUNNEL_TOKEN, token.filterNot { it.isWhitespace() }).apply()
    }

    companion object {
        private const val PREFS_NAME = "woka_waserver_prefs"
        private const val KEY_NOKIA_PIN = "nokia_pin"
        private const val KEY_PHONE_NUMBER = "wa_phone_number"
        private const val KEY_TUNNEL_MODE = "cloudflare_tunnel_mode"
        private const val KEY_TUNNEL_TOKEN = "cloudflare_tunnel_token"
        const val DEFAULT_PIN = "1234"

        fun isValidPin(value: String): Boolean {
            val trimmed = value.trim()
            return trimmed.length in 4..6 && trimmed.all { it.isDigit() }
        }
    }
}
