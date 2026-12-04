package com.example.util

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AppExitJournalTest {
    @Test fun reasonLabelsCoverCrashAndAnr() {
        assertEquals("falha (crash)", AppExitJournal.reasonLabel(4))
        assertEquals("ANR (travou)", AppExitJournal.reasonLabel(6))
        assertEquals("falha nativa", AppExitJournal.reasonLabel(5))
        assertEquals("motivo 99", AppExitJournal.reasonLabel(99))
    }

    @Test fun throwableFormatKeepsClassMessageAndCause() {
        val error = IllegalStateException("fora", SecurityException("sem BLUETOOTH_CONNECT"))
        val text = AppExitJournal.formatThrowable(error)
        assertTrue(text.startsWith("java.lang.IllegalStateException: fora"))
        assertTrue(text.contains("causa: java.lang.SecurityException: sem BLUETOOTH_CONNECT"))
        assertTrue(text.contains("  at "))
    }

    @Test fun handledFailuresShowInSummary() {
        val context = RuntimeEnvironment.getApplication()
        AppExitJournal.recordHandled(context, IllegalArgumentException("teste"))
        val summary = AppExitJournal.summary(context)
        assertTrue(summary.any { it.contains("IllegalArgumentException: teste") && it.contains("[tratada]") })
    }
}
