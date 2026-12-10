package com.example.data.hband

import android.content.SharedPreferences
import com.example.data.model.RememberedWatchBattery

/**
 * Guarda a última carga real lida de cada relógio (por MAC), para a tela mostrar
 * "Última carga: 63% · há 2 h" quando o relógio está desconectado, em vez de "--".
 * Nunca guarda valor simulado nem fora de 0..100.
 */
object WatchBatteryMemory {
    private const val KEY_PCT = "watch_battery_last_pct_"
    private const val KEY_AT = "watch_battery_last_at_"

    fun save(prefs: SharedPreferences, mac: String, percent: Int, atMillis: Long) {
        if (mac.isBlank() || percent !in 0..100) return
        val id = mac.uppercase()
        prefs.edit().putInt(KEY_PCT + id, percent).putLong(KEY_AT + id, atMillis).apply()
    }

    fun load(prefs: SharedPreferences, mac: String?): RememberedWatchBattery? {
        if (mac.isNullOrBlank()) return null
        val id = mac.uppercase()
        if (!prefs.contains(KEY_PCT + id)) return null
        val pct = prefs.getInt(KEY_PCT + id, -1).takeIf { it in 0..100 } ?: return null
        return RememberedWatchBattery(pct, prefs.getLong(KEY_AT + id, 0L))
    }

    /** "agora", "há 5 min", "há 2 h", "há 3 dias". Nulo quando não há horário. */
    fun ageLabel(updatedAtMillis: Long?, nowMillis: Long): String? {
        val at = updatedAtMillis?.takeIf { it > 0 } ?: return null
        val minutes = ((nowMillis - at) / 60_000L).coerceAtLeast(0)
        return when {
            minutes < 2 -> "agora"
            minutes < 60 -> "há $minutes min"
            minutes < 24 * 60 -> "há ${minutes / 60} h"
            else -> "há ${minutes / (24 * 60)} ${if (minutes / (24 * 60) == 1L) "dia" else "dias"}"
        }
    }

    /** Carga lida há mais de 20 min não é "a carga de agora": não entra no envio ao Core. */
    const val UPLOAD_MAX_AGE_MS = 20 * 60 * 1000L
}
