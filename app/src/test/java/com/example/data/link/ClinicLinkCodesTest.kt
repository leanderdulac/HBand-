package com.example.data.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClinicLinkCodesTest {
    @Test fun deep_link_extracts_and_normalizes_query_code() {
        assertEquals("ABCD-EFGH", ClinicLinkCodes.parseDeepLink("next2u://link?c=abcd-efgh"))
        assertEquals("ABCD-EFGH", ClinicLinkCodes.parseDeepLink("next2u://link?c=abcd efgh"))
        assertEquals("ABCD-EFGH", ClinicLinkCodes.parseDeepLink("next2u://link?c=ABCDEFGH"))
        assertEquals("ABCD-EFGH", ClinicLinkCodes.parseDeepLink("NEXT2U://LINK?c=ab%20cd-efgh"))
        assertEquals("WXYZ-1234", ClinicLinkCodes.parseDeepLink("next2u://link/?c=wxyz1234&utm=ignored"))
    }

    @Test fun deep_link_rejects_other_schemes_hosts_and_missing_code() {
        assertNull(ClinicLinkCodes.parseDeepLink("https://link?c=ABCD-EFGH"))
        assertNull(ClinicLinkCodes.parseDeepLink("next2u://other?c=ABCD-EFGH"))
        assertNull(ClinicLinkCodes.parseDeepLink("next2u://link"))
        assertNull(ClinicLinkCodes.parseDeepLink("next2u://link?x=ABCD-EFGH"))
        assertNull(ClinicLinkCodes.parseDeepLink(null))
    }

    @Test fun normalization_is_case_insensitive_and_accepts_hyphen_or_spaces() {
        assertEquals("ABCD-1234", ClinicLinkCodes.normalize(" abcd-1234 "))
        assertEquals("ABCD-1234", ClinicLinkCodes.normalize("abcd1234"))
        assertEquals("ABCD-1234", ClinicLinkCodes.normalize("ABCD 1234"))
        assertTrue(ClinicLinkCodes.isComplete("xxxx-xxxx"))
        assertTrue(ClinicLinkCodes.isComplete("XXXXXXXX"))
        assertFalse(ClinicLinkCodes.isComplete("ABC"))
        assertEquals("ABCD-12", ClinicLinkCodes.display("abcd12"))
    }
}
