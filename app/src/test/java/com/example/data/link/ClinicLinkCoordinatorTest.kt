package com.example.data.link

import com.example.data.model.RedeemLinkCodeRequest
import com.example.data.model.RedeemLinkCodeResponse
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import java.io.IOException

class ClinicLinkCoordinatorTest {
    @Test fun paired_watch_redeems_immediately_and_saves_linked_device() = runBlocking {
        val store = MemoryClinicLinkStore()
        val sent = mutableListOf<RedeemLinkCodeRequest>()
        val coordinator = ClinicLinkCoordinator(
            store = store,
            client = { body ->
                sent += body
                Response.success(RedeemLinkCodeResponse(ok = true, status = "LINKED", device_id = body.device_id))
            },
            deviceIdProvider = { "C4:E3:42:AA:30:A4" },
        )
        val result = coordinator.submit("abcd1234")
        assertEquals(ClinicLinkMessages.SUCCESS, result.message)
        assertTrue(result.linkedNow)
        assertNull(store.pendingCode())
        assertEquals("C4:E3:42:AA:30:A4", store.linkedDeviceId())
        assertEquals(listOf(RedeemLinkCodeRequest("ABCD-1234", "C4:E3:42:AA:30:A4")), sent)
    }

    @Test fun already_linked_status_is_treated_as_success() = runBlocking {
        val store = MemoryClinicLinkStore()
        val coordinator = ClinicLinkCoordinator(
            store = store,
            client = {
                Response.success(RedeemLinkCodeResponse(ok = true, status = "ALREADY_LINKED", device_id = it.device_id))
            },
            deviceIdProvider = { "C4:E3:42:AA:30:A4" },
        )
        val result = coordinator.submit("ABCD-1234")
        assertEquals(ClinicLinkMessages.SUCCESS, result.message)
        assertNull(store.pendingCode())
    }

    @Test fun unpaired_watch_keeps_pending_code_until_mac_arrives() = runBlocking {
        val store = MemoryClinicLinkStore()
        var mac: String? = null
        val sent = mutableListOf<RedeemLinkCodeRequest>()
        val coordinator = ClinicLinkCoordinator(
            store = store,
            client = { body ->
                sent += body
                Response.success(RedeemLinkCodeResponse(ok = true, status = "LINKED", device_id = body.device_id))
            },
            deviceIdProvider = { mac },
        )
        val pending = coordinator.submit("ab cd-1234")
        assertEquals(ClinicLinkMessages.PENDING, pending.message)
        assertEquals("ABCD-1234", store.pendingCode())
        assertTrue(sent.isEmpty())

        mac = "C4:E3:42:AA:30:A4"
        val redeemed = coordinator.onPairedDeviceAvailable()
        assertEquals(ClinicLinkMessages.SUCCESS, redeemed?.message)
        assertNull(store.pendingCode())
        assertEquals("C4:E3:42:AA:30:A4", store.linkedDeviceId())
        assertEquals(1, sent.size)
    }

    @Test fun http_errors_map_to_portuguese_and_clear_pending_only_when_specified() = runBlocking {
        suspend fun redeem(code: Int): Pair<ClinicLinkSnapshot, MemoryClinicLinkStore> {
            val store = MemoryClinicLinkStore()
            val coordinator = ClinicLinkCoordinator(
                store = store,
                client = { Response.error(code, "{}".toResponseBody()) },
                deviceIdProvider = { "C4:E3:42:AA:30:A4" },
            )
            return coordinator.submit("ABCD-1234") to store
        }

        val invalid = redeem(404)
        assertEquals(ClinicLinkMessages.INVALID, invalid.first.message)
        assertNull(invalid.second.pendingCode())

        val expired = redeem(410)
        assertEquals(ClinicLinkMessages.EXPIRED, expired.first.message)
        assertNull(expired.second.pendingCode())

        val conflict = redeem(409)
        assertEquals(ClinicLinkMessages.CONFLICT, conflict.first.message)
        assertEquals("ABCD-1234", conflict.second.pendingCode())
    }

    @Test fun network_failure_keeps_pending_code_for_retry() = runBlocking {
        val store = MemoryClinicLinkStore()
        val coordinator = ClinicLinkCoordinator(
            store = store,
            client = { throw IOException("offline") },
            deviceIdProvider = { "C4:E3:42:AA:30:A4" },
        )
        val result = coordinator.submit("ABCD-1234")
        assertEquals(ClinicLinkMessages.NETWORK, result.message)
        assertEquals("ABCD-1234", store.pendingCode())
        assertNull(store.linkedDeviceId())
    }

    @Test fun placeholder_device_id_is_treated_as_unpaired() = runBlocking {
        val store = MemoryClinicLinkStore()
        val coordinator = ClinicLinkCoordinator(
            store = store,
            client = { error("must not redeem placeholder") },
            deviceIdProvider = { "HBAND-B57-89A4" },
        )
        val result = coordinator.submit("ABCD-1234")
        assertEquals(ClinicLinkMessages.PENDING, result.message)
        assertEquals("ABCD-1234", store.pendingCode())
    }
}
