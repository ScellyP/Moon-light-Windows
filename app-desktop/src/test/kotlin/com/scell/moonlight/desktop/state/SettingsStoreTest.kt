package com.scell.moonlight.desktop.state

import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsStoreTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun persistsAndReloadsSettingsAtomically() {
        val file = File(tempDir, "settings.json")
        val store = SettingsStore(file)
        assertTrue(store.current.coverTint)
        assertEquals("off", store.current.starPattern)

        store.update {
            it.copy(
                userName = "Chirag",
                coverTint = false,
                starPattern = "random",
                animatedSky = true,
                crossfadeSeconds = 6,
                lanSyncEnabled = true,
                lanSyncPort = 28445,
            )
        }

        val reloaded = SettingsStore(file)
        assertEquals("Chirag", reloaded.current.userName)
        assertFalse(reloaded.current.coverTint)
        assertEquals("random", reloaded.current.starPattern)
        assertTrue(reloaded.current.animatedSky)
        assertEquals(6, reloaded.current.crossfadeSeconds)
        assertTrue(reloaded.current.lanSyncEnabled)
        assertEquals(28445, reloaded.current.lanSyncPort)
    }
}
