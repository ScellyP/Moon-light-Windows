package com.scell.moonlight.sync

import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GmtSyncScheduleTest {

    @Test
    fun alignsToQuarterHourGmtBoundaries() {
        val t0 = Instant.parse("2026-04-12T10:00:00Z").toEpochMilli()
        assertEquals(
            Instant.parse("2026-04-12T10:15:00Z").toEpochMilli(),
            GmtSyncSchedule.nextBoundaryMs(t0),
        )

        val t7 = Instant.parse("2026-04-12T10:07:32.450Z").toEpochMilli()
        assertEquals(
            Instant.parse("2026-04-12T10:15:00Z").toEpochMilli(),
            GmtSyncSchedule.nextBoundaryMs(t7),
        )
        assertEquals(7L * 60_000L + 27_550L, GmtSyncSchedule.delayUntilNextBoundaryMs(t7))

        val t29 = Instant.parse("2026-04-12T10:29:59.500Z").toEpochMilli()
        // Within MIN_DELAY_MS (2s), skips to the following :45 boundary to avoid double-firing.
        assertEquals(
            Instant.parse("2026-04-12T10:45:00Z").toEpochMilli(),
            GmtSyncSchedule.nextBoundaryMs(t29),
        )
        assertEquals(
            Instant.parse("2026-04-12T10:30:00Z").toEpochMilli(),
            GmtSyncSchedule.nextBoundaryMs(t29, minDelayMs = 100L),
        )

        val t50 = Instant.parse("2026-04-12T23:50:10Z").toEpochMilli()
        assertEquals(
            Instant.parse("2026-04-13T00:00:00Z").toEpochMilli(),
            GmtSyncSchedule.nextBoundaryMs(t50),
        )
    }

    @Test
    fun epochAndNegativeEdgeCases() {
        assertEquals(900_000L, GmtSyncSchedule.nextBoundaryMs(0L))
        assertEquals(900_000L, GmtSyncSchedule.nextBoundaryMs(1L))
        assertEquals(0L, GmtSyncSchedule.nextBoundaryMs(-10_000L))
        assertEquals(-900_000L, GmtSyncSchedule.nextBoundaryMs(-900_001L, minDelayMs = 1L))
    }

    @Test
    fun unaffectedByHalfHourAndDstLocalTimeZones() {
        val original = TimeZone.getDefault()
        try {
            val now = Instant.parse("2026-07-15T14:22:00Z").toEpochMilli()
            val expectedNext = Instant.parse("2026-07-15T14:30:00Z").toEpochMilli()
            for (tzId in listOf("UTC", "GMT", "Asia/Kolkata", "America/New_York", "Pacific/Auckland")) {
                TimeZone.setDefault(TimeZone.getTimeZone(tzId))
                assertEquals(expectedNext, GmtSyncSchedule.nextBoundaryMs(now), "Wrong boundary for $tzId")
                assertEquals("14:30 GMT", GmtSyncSchedule.formatGmtTime(expectedNext), "Wrong format for $tzId")
            }
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test
    fun lanSyncManagerSchedulesGmtChecksAndDetectsLibraryChanges() {
        val libRoot = Files.createTempDirectory("moonlight-gmt-lib-").toFile()
        val syncDir = Files.createTempDirectory("moonlight-gmt-sync-").toFile()
        val libraryChanges = AtomicInteger(0)
        val manager = LanSyncManager(
            libraryRoot = libRoot,
            syncDir = syncDir,
            port = 0,
            onLibraryChanged = { libraryChanges.incrementAndGet() },
        )
        try {
            assertFalse(manager.runScheduledCheck().ran)

            val started = manager.start()
            assertTrue(started.isSuccess)
            val status = started.getOrThrow()
            assertTrue(status.nextScheduledCheckAtMs > 0L)
            assertEquals(0L, status.nextScheduledCheckAtMs % GmtSyncSchedule.INTERVAL_MS)

            val checkTime1 = Instant.parse("2026-04-12T12:15:00Z").toEpochMilli()
            val first = manager.runScheduledCheck(nowMs = checkTime1)
            assertTrue(first.ran)
            assertFalse(first.libraryChanged)
            assertEquals(0, libraryChanges.get())
            assertEquals(checkTime1, manager.status.value.lastScheduledCheckAtMs)

            // Add a playlist file on disk between ticks
            val playlistsDir = File(libRoot, "playlists").apply { mkdirs() }
            File(playlistsDir, "roadtrip.json").writeText(
                """{"id":"roadtrip","name":"Road Trip","songs":[]}""",
                Charsets.UTF_8,
            )

            val checkTime2 = Instant.parse("2026-04-12T12:30:00Z").toEpochMilli()
            val second = manager.runScheduledCheck(nowMs = checkTime2)
            assertTrue(second.ran)
            assertTrue(second.libraryChanged)
            assertEquals(1, libraryChanges.get())
            assertEquals(checkTime2, manager.status.value.lastScheduledCheckAtMs)
            assertTrue(manager.status.value.lastSyncMessage.contains("12:30 GMT"))

            // Subsequent tick with no further changes should not re-trigger onLibraryChanged
            val checkTime3 = Instant.parse("2026-04-12T12:45:00Z").toEpochMilli()
            val third = manager.runScheduledCheck(nowMs = checkTime3)
            assertTrue(third.ran)
            assertFalse(third.libraryChanged)
            assertEquals(1, libraryChanges.get())

            // Concurrent refreshStatus during scheduled checks must complete cleanly without deadlock.
            val refreshThread = Thread {
                repeat(10) { manager.refreshStatus() }
            }
            refreshThread.start()
            val fourth = manager.runScheduledCheck(nowMs = Instant.parse("2026-04-12T13:00:00Z").toEpochMilli())
            refreshThread.join(5_000L)
            assertFalse(refreshThread.isAlive, "refreshStatus deadlocked during runScheduledCheck")
            assertTrue(fourth.ran)
        } finally {
            manager.stop()
            assertEquals(0L, manager.status.value.nextScheduledCheckAtMs)
            libRoot.deleteRecursively()
            syncDir.deleteRecursively()
        }
    }
}
