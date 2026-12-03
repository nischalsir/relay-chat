package com.talkora.ui.profile

import com.talkora.core.contracts.BackupStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class BackupTextTest {
    private val now = Instant.parse("2026-12-03T15:00:00Z")

    @Test
    fun `easy PINs are turned away`() {
        listOf("000000", "111111", "123456", "654321", "345678").forEach { assertTrue(it, weakPin(it)) }
        listOf("204816", "112233", "135790", "120456").forEach { assertFalse(it, weakPin(it)) }
    }

    @Test
    fun `backup times read naturally`() {
        assertEquals("Today, 09:30", backupTime(Instant.parse("2026-12-03T09:30:00Z"), now, ZoneOffset.UTC))
        assertEquals("Yesterday, 23:10", backupTime(Instant.parse("2026-12-02T23:10:00Z"), now, ZoneOffset.UTC))
        assertTrue(backupTime(Instant.parse("2026-11-20T08:05:00Z"), now, ZoneOffset.UTC).startsWith("20 "))
    }

    @Test
    fun `summary says what is happening`() {
        assertEquals("Not backed up yet", backupSummary(BackupStatus(on = true), now))
        assertEquals("Backing up…", backupSummary(BackupStatus(on = true, running = true), now))
        assertTrue(backupSummary(BackupStatus(on = true, lastMadeAt = now, sizeBytes = 2_000_000), now).endsWith("· 1.9 MB"))
    }

    @Test
    fun `restore notes count messages`() {
        assertEquals("Backup restored.", restoredNote(0))
        assertEquals("Restored 1 message.", restoredNote(1))
        assertEquals("Restored 12 messages.", restoredNote(12))
    }
}
