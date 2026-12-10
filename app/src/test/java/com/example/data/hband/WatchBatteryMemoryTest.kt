package com.example.data.hband

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.HBandDevice
import com.example.data.model.RememberedWatchBattery
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WatchBatteryMemoryTest {
    private val prefs get() = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences("battery_memory_test", Context.MODE_PRIVATE).also { it.edit().clear().commit() }

    @Test fun saves_and_loads_per_watch_ignoring_mac_case() {
        val p = prefs
        WatchBatteryMemory.save(p, "59:75:fa:45:21:2e", 63, 1_000L)
        assertEquals(RememberedWatchBattery(63, 1_000L), WatchBatteryMemory.load(p, "59:75:FA:45:21:2E"))
        assertNull(WatchBatteryMemory.load(p, "AA:BB:CC:DD:EE:FF"))
        assertNull(WatchBatteryMemory.load(p, null))
    }

    @Test fun rejects_out_of_range_and_keeps_zero() {
        val p = prefs
        WatchBatteryMemory.save(p, "AA", 101, 1L)
        WatchBatteryMemory.save(p, "AA", -1, 1L)
        assertNull(WatchBatteryMemory.load(p, "AA"))
        WatchBatteryMemory.save(p, "AA", 0, 1L)
        assertEquals(0, WatchBatteryMemory.load(p, "AA")?.percent)
    }

    @Test fun age_label_is_human_in_portuguese() {
        val now = 10_000_000_000L
        assertNull(WatchBatteryMemory.ageLabel(null, now))
        assertEquals("agora", WatchBatteryMemory.ageLabel(now - 30_000, now))
        assertEquals("há 5 min", WatchBatteryMemory.ageLabel(now - 5 * 60_000, now))
        assertEquals("há 2 h", WatchBatteryMemory.ageLabel(now - 2 * 3_600_000, now))
        assertEquals("há 1 dia", WatchBatteryMemory.ageLabel(now - 25 * 3_600_000, now))
        assertEquals("há 3 dias", WatchBatteryMemory.ageLabel(now - 73 * 3_600_000, now))
    }

    @Test fun disconnected_device_shows_remembered_charge_and_never_claims_connected() {
        val d = HBandDevice(isConnected = true, batteryLevel = 90)
            .disconnectedWithBattery(RememberedWatchBattery(63, 5L))
        assertFalse(d.isConnected)
        assertEquals(63, d.batteryLevel)
        assertEquals(5L, d.batteryUpdatedAtMillis)
        val none = d.disconnectedWithBattery(null)
        assertNull(none.batteryLevel)
    }
}
