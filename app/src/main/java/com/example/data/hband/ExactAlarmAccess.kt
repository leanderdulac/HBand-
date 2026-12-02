package com.example.data.hband

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * Pure decisions about SCHEDULE_EXACT_ALARM, kept free of Android APIs so they
 * can be unit-tested. On API 31+ the user can deny "Alarmes e lembretes";
 * exact alarms then throw SecurityException unless the app checks first.
 */
object ExactAlarmPolicy {
    fun needsUserGrant(sdkInt: Int, canScheduleExact: Boolean): Boolean =
        sdkInt >= 31 && !canScheduleExact

    /** Non-blocking banner: only after a watch is paired, and only while denied. */
    fun shouldPrompt(needsGrant: Boolean, dismissed: Boolean, hasPairedWatch: Boolean): Boolean =
        needsGrant && !dismissed && hasPairedWatch

    fun statusText(allowed: Boolean): String =
        if (allowed) "Permitidos: o relógio pode reconectar no horário, mesmo em segundo plano."
        else "Não permitidos: o relógio pode demorar mais para reconectar quando o app estiver fechado."
}

/** Thin Android wrapper around [AlarmManager.canScheduleExactAlarms] and the system request. */
object ExactAlarmAccess {
    private const val PREFS = "exact_alarm_access"
    private const val KEY_DISMISSED = "prompt_dismissed"

    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return try {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
            alarm.canScheduleExactAlarms()
        } catch (_: Throwable) {
            false
        }
    }

    fun needsUserGrant(context: Context): Boolean =
        ExactAlarmPolicy.needsUserGrant(Build.VERSION.SDK_INT, canScheduleExact(context))

    fun wasDismissed(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DISMISSED, false)

    fun markDismissed(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_DISMISSED, true).apply()
    }

    fun openSettings(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val packageUri = Uri.parse("package:${context.packageName}")
        val request = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).setData(packageUri)
        request.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(request)
        } catch (_: Exception) {
            try {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(packageUri)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (_: Exception) {
            }
        }
    }
}
