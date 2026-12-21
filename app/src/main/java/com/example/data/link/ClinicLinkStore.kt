package com.example.data.link

import android.content.SharedPreferences

interface ClinicLinkStore {
    fun pendingCode(): String?
    fun savePending(code: String)
    fun clearPending()
    fun markLinked(deviceId: String)
    fun linkedDeviceId(): String?
}

class PrefsClinicLinkStore(
    private val prefs: SharedPreferences,
) : ClinicLinkStore {
    override fun pendingCode(): String? =
        prefs.getString(KEY_PENDING, null)?.trim()?.takeIf { it.isNotEmpty() }

    override fun savePending(code: String) {
        prefs.edit().putString(KEY_PENDING, code).apply()
    }

    override fun clearPending() {
        prefs.edit().remove(KEY_PENDING).apply()
    }

    override fun markLinked(deviceId: String) {
        prefs.edit().putString(KEY_LINKED_DEVICE, deviceId).apply()
    }

    override fun linkedDeviceId(): String? =
        prefs.getString(KEY_LINKED_DEVICE, null)?.trim()?.takeIf { it.isNotEmpty() }

    companion object {
        const val KEY_PENDING = "pending_link_code"
        const val KEY_LINKED_DEVICE = "clinic_linked_device_id"
    }
}

class MemoryClinicLinkStore : ClinicLinkStore {
    private var pending: String? = null
    private var linked: String? = null
    override fun pendingCode(): String? = pending
    override fun savePending(code: String) { pending = code }
    override fun clearPending() { pending = null }
    override fun markLinked(deviceId: String) { linked = deviceId }
    override fun linkedDeviceId(): String? = linked
}
