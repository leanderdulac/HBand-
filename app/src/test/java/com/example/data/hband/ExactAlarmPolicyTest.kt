package com.example.data.hband

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExactAlarmPolicyTest {
    @Test fun needsUserGrant_only_from_api_31_when_denied() {
        assertFalse(ExactAlarmPolicy.needsUserGrant(30, false))
        assertFalse(ExactAlarmPolicy.needsUserGrant(31, true))
        assertFalse(ExactAlarmPolicy.needsUserGrant(36, true))
        assertTrue(ExactAlarmPolicy.needsUserGrant(31, false))
        assertTrue(ExactAlarmPolicy.needsUserGrant(36, false))
    }

    @Test fun prompt_is_non_blocking_and_only_after_pairing() {
        assertTrue(ExactAlarmPolicy.shouldPrompt(needsGrant = true, dismissed = false, hasPairedWatch = true))
        assertFalse(ExactAlarmPolicy.shouldPrompt(needsGrant = false, dismissed = false, hasPairedWatch = true))
        assertFalse(ExactAlarmPolicy.shouldPrompt(needsGrant = true, dismissed = true, hasPairedWatch = true))
        assertFalse(ExactAlarmPolicy.shouldPrompt(needsGrant = true, dismissed = false, hasPairedWatch = false))
    }

    @Test fun status_text_tells_the_patient_when_alarms_are_denied() {
        assertTrue(ExactAlarmPolicy.statusText(allowed = true).startsWith("Permitidos"))
        assertTrue(ExactAlarmPolicy.statusText(allowed = false).startsWith("Não permitidos"))
    }
}
