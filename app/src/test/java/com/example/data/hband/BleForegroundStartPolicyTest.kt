package com.example.data.hband

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BleForegroundStartPolicyTest {
    @Test fun noStartWithoutNearbyDevicesOnAndroid12Plus() {
        assertFalse(BleForegroundStartPolicy.shouldRequestStart(sdkInt = 34, connectGranted = false, alreadyForeground = false))
        assertFalse(BleForegroundStartPolicy.shouldRequestStart(sdkInt = 31, connectGranted = false, alreadyForeground = false))
        assertTrue(BleForegroundStartPolicy.shouldRequestStart(sdkInt = 36, connectGranted = true, alreadyForeground = false))
    }

    @Test fun olderAndroidHasNoRuntimeBluetoothPermission() {
        assertTrue(BleForegroundStartPolicy.shouldRequestStart(sdkInt = 30, connectGranted = false, alreadyForeground = false))
    }

    @Test fun noSecondStartPromiseWhileAlreadyForeground() {
        assertFalse(BleForegroundStartPolicy.shouldRequestStart(sdkInt = 36, connectGranted = true, alreadyForeground = true))
    }

    @Test fun watchdogRearmsOnlyWhileStorageIsOpening() {
        assertTrue(BleForegroundStartPolicy.watchdogShouldRearmWhileStarting(storageOpening = true))
        assertFalse(BleForegroundStartPolicy.watchdogShouldRearmWhileStarting(storageOpening = false))
    }
}
