package com.example.data.hband

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import com.example.HBandHealthSyncApp

/** Pure decisions for the BLE watchdog, unit-tested without Android. */
object ReconnectWatchdogPolicy {
    const val INTERVAL_MS = 7 * 60_000L

    fun shouldReconnect(autoReconnect: Boolean, hasPersistedSession: Boolean, hardwareConnected: Boolean, userStopped: Boolean): Boolean =
        autoReconnect && hasPersistedSession && !hardwareConnected && !userStopped

    fun shouldKeepArmed(autoReconnect: Boolean, hasPersistedSession: Boolean, userStopped: Boolean): Boolean =
        autoReconnect && hasPersistedSession && !userStopped

    /** Exact alarms need SCHEDULE_EXACT_ALARM on 31+; fall back to an inexact Doze-allowed alarm. */
    fun useExactAlarm(sdkInt: Int, canScheduleExact: Boolean): Boolean = sdkInt < 31 || canScheduleExact

    /** After a SecurityException, never retry exact. If inexact already failed, use WorkManager. */
    fun fallbackAfterRefusal(alreadyTriedInexact: Boolean): WatchdogScheduleFallback =
        if (!alreadyTriedInexact) WatchdogScheduleFallback.INEXACT else WatchdogScheduleFallback.WORK_MANAGER
}

enum class WatchdogScheduleFallback { INEXACT, WORK_MANAGER }

/**
 * Wakes every ~7 minutes (even in Doze) to reconnect the VE30 if the link dropped and
 * flush pending readings. Mirrors the H Band app's reconnector, without extra permissions.
 */
object HBandReconnectWatchdog {
    private const val REQUEST_CODE = 2102
    const val ACTION_TICK = "com.example.data.hband.WATCHDOG_TICK"

    fun schedule(context: Context) {
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        if (alarm == null) {
            com.example.worker.WatchdogFallbackWorker.enqueue(context)
            return
        }
        val triggerAt = SystemClock.elapsedRealtime() + ReconnectWatchdogPolicy.INTERVAL_MS
        val pending = pendingIntent(context)
        // canScheduleExactAlarms() itself has thrown on some OEM builds; never let it escape.
        val canExact = try {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarm.canScheduleExactAlarms()
        } catch (_: Throwable) {
            false
        }
        val scheduled = try {
            if (ReconnectWatchdogPolicy.useExactAlarm(Build.VERSION.SDK_INT, canExact)) {
                alarm.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
            } else {
                alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
            }
            true
        } catch (error: SecurityException) {
            // Permission revoked between the check and the call, or the OEM
            // also rejected the inexact path: degrade, never crash the receiver.
            try {
                alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
                true
            } catch (again: SecurityException) {
                android.util.Log.w("HBandWatchdog", "Inexact watchdog alarm also refused", again)
                false
            }
        } catch (error: Exception) {
            android.util.Log.e("HBandWatchdog", "Unable to schedule watchdog alarm", error)
            false
        }
        if (scheduled) com.example.worker.WatchdogFallbackWorker.cancel(context)
        else com.example.worker.WatchdogFallbackWorker.enqueue(context)
    }

    /** Re-arm after SCHEDULE_EXACT_ALARM is granted or revoked; no-op without a session. */
    fun rescheduleIfNeeded(context: Context) {
        val app = context.applicationContext as? HBandHealthSyncApp ?: return
        val manager = app.readyBleManagerOrNull() ?: return
        if (ReconnectWatchdogPolicy.shouldKeepArmed(
                manager.isAutoReconnectEnabled, manager.hasPersistedSession(), app.startupStopRequested,
            )
        ) schedule(context) else cancel(context)
    }

    fun cancel(context: Context) {
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        alarm.cancel(pendingIntent(context))
    }

    private fun pendingIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, HBandWatchdogReceiver::class.java).setAction(ACTION_TICK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}

class HBandWatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ->
                HBandReconnectWatchdog.rescheduleIfNeeded(context)
            HBandReconnectWatchdog.ACTION_TICK -> handleTick(context)
        }
    }

    companion object {
        /** Shared by the exact/inexact alarm and the WorkManager fallback. Never throws. */
        fun handleTick(context: Context) {
            val app = context.applicationContext as? HBandHealthSyncApp ?: return
            val manager = app.readyBleManagerOrNull()
            if (manager == null) {
                // Cold process woken by this alarm: storage is still opening. Keep the chain;
                // the next tick finds the runtime. Unavailable storage ends it.
                val opening = app.storageStartup.state.value == com.example.data.local.StorageStartupState.OPENING
                if (BleForegroundStartPolicy.watchdogShouldRearmWhileStarting(opening)) {
                    HBandReconnectWatchdog.schedule(context)
                }
                return
            }
            val persisted = manager.hasPersistedSession()
            val userStopped = app.startupStopRequested
            if (!ReconnectWatchdogPolicy.shouldKeepArmed(manager.isAutoReconnectEnabled, persisted, userStopped)) return
            try {
                manager.releaseStaleConnectAttempt()
                if (ReconnectWatchdogPolicy.shouldReconnect(
                        manager.isAutoReconnectEnabled, persisted, manager.isHardwareConnected.value, userStopped)
                ) {
                    // Exact-alarm ticks are a background-start exemption. Inexact/WorkManager
                    // ticks may be refused; reconnect() already swallows that exception.
                    HBandBleService.reconnect(context)
                }
                app.requestImmediateUpload()
            } catch (error: Exception) {
                android.util.Log.e("HBandWatchdog", "Watchdog tick failed", error)
            }
            HBandReconnectWatchdog.schedule(context)
        }
    }
}
