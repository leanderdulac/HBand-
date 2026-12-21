package com.example.data.link

import com.example.data.ingest.IngestPayloadMapper
import com.example.data.model.RedeemLinkCodeRequest
import com.example.data.model.RedeemLinkCodeResponse
import kotlinx.coroutines.CancellationException
import retrofit2.Response
import java.io.IOException

data class ClinicLinkSnapshot(
    val pendingCode: String? = null,
    val linkedDeviceId: String? = null,
    val message: String? = null,
    val isError: Boolean = false,
    val linkedNow: Boolean = false,
)

fun interface ClinicLinkRedeemClient {
    suspend fun redeem(body: RedeemLinkCodeRequest): Response<RedeemLinkCodeResponse>
}

/**
 * Resgata o código quando o MAC já existe; senão guarda [ClinicLinkStore.pendingCode]
 * até o relógio parear. Falha de rede mantém a pendência. 200/404/410 limpam.
 */
class ClinicLinkCoordinator(
    private val store: ClinicLinkStore,
    private val client: ClinicLinkRedeemClient,
    private val deviceIdProvider: () -> String?,
) {
    fun snapshot(message: String? = null, isError: Boolean = false, linkedNow: Boolean = false) =
        ClinicLinkSnapshot(
            pendingCode = store.pendingCode(),
            linkedDeviceId = store.linkedDeviceId(),
            message = message,
            isError = isError,
            linkedNow = linkedNow,
        )

    fun isLinkedFor(deviceId: String?): Boolean {
        val linked = store.linkedDeviceId() ?: return false
        if (deviceId.isNullOrBlank()) return true
        return linked.equals(deviceId, ignoreCase = true)
    }

    suspend fun submit(rawCode: String): ClinicLinkSnapshot {
        if (!ClinicLinkCodes.isComplete(rawCode)) {
            return snapshot(ClinicLinkMessages.INCOMPLETE, isError = true)
        }
        val code = ClinicLinkCodes.normalize(rawCode)
        store.savePending(code)
        val deviceId = usableDeviceId(deviceIdProvider())
        if (deviceId == null) {
            return snapshot(ClinicLinkMessages.PENDING)
        }
        return redeemPending(code, deviceId)
    }

    suspend fun onPairedDeviceAvailable(): ClinicLinkSnapshot? {
        val pending = store.pendingCode() ?: return null
        val deviceId = usableDeviceId(deviceIdProvider()) ?: return null
        if (!ClinicLinkCodes.isComplete(pending)) {
            store.clearPending()
            return snapshot(ClinicLinkMessages.INVALID, isError = true)
        }
        return redeemPending(ClinicLinkCodes.normalize(pending), deviceId)
    }

    private suspend fun redeemPending(code: String, deviceId: String): ClinicLinkSnapshot {
        val response = try {
            client.redeem(RedeemLinkCodeRequest(code = code, device_id = deviceId))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            return snapshot(ClinicLinkMessages.NETWORK, isError = true)
        } catch (_: Exception) {
            return snapshot(ClinicLinkMessages.NETWORK, isError = true)
        }
        return interpret(response.code(), response.body(), deviceId)
    }

    private fun interpret(
        httpCode: Int,
        body: RedeemLinkCodeResponse?,
        deviceId: String,
    ): ClinicLinkSnapshot = when (httpCode) {
        200 -> {
            store.clearPending()
            store.markLinked(body?.device_id?.takeIf { it.isNotBlank() } ?: deviceId)
            snapshot(ClinicLinkMessages.SUCCESS, linkedNow = true)
        }
        404 -> {
            store.clearPending()
            snapshot(ClinicLinkMessages.INVALID, isError = true)
        }
        410 -> {
            store.clearPending()
            snapshot(ClinicLinkMessages.EXPIRED, isError = true)
        }
        409 -> snapshot(ClinicLinkMessages.CONFLICT, isError = true)
        else -> snapshot(ClinicLinkMessages.NETWORK, isError = true)
    }

    companion object {
        fun usableDeviceId(raw: String?): String? {
            val resolved = IngestPayloadMapper.resolveDeviceId(raw)
            if (resolved.isBlank() || IngestPayloadMapper.isPlaceholderDeviceId(resolved)) return null
            return resolved
        }
    }
}
