package com.example.data.hband

/**
 * Pure rules for starting the connected-device foreground service, unit-tested without Android.
 *
 * Every `startForegroundService()` the system accepts must be answered by `startForeground()`.
 * When `startForeground()` throws (for example Android 14+ refusing `connectedDevice` without a
 * Bluetooth permission), stopping the service does not cancel that promise: Android kills the
 * process with "Context.startForegroundService() did not then call Service.startForeground()".
 * So the safe move is to not ask for a start we cannot honour, and not ask again while the
 * service is already in the foreground (the reconnect loop used to ask on every attempt).
 */
object BleForegroundStartPolicy {
    /** Android 12+ needs Nearby devices (BLUETOOTH_CONNECT) to use the watch at all. */
    fun hasBluetoothRuntimePermission(sdkInt: Int, connectGranted: Boolean): Boolean =
        sdkInt < 31 || connectGranted

    fun shouldRequestStart(sdkInt: Int, connectGranted: Boolean, alreadyForeground: Boolean): Boolean =
        !alreadyForeground && hasBluetoothRuntimePermission(sdkInt, connectGranted)

    /**
     * Watchdog tick that found the runtime still opening (cold process woken by the alarm):
     * keep the 7-minute chain alive instead of dropping it. When storage is unavailable the
     * runtime will never come up in this process, so stop waking the device.
     */
    fun watchdogShouldRearmWhileStarting(storageOpening: Boolean): Boolean = storageOpening
}
