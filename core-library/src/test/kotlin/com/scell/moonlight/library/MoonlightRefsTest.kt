package com.scell.moonlight.library

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MoonlightRefsTest {
    @Test
    fun rejectsUnsafeRefs() {
        assertFalse(MoonlightRefs.isSafeRef(""))
        assertFalse(MoonlightRefs.isSafeRef("/Songs/a.mp3"))
        assertFalse(MoonlightRefs.isSafeRef("Songs\\a.mp3"))
        assertFalse(MoonlightRefs.isSafeRef("Songs/../a.mp3"))
        assertTrue(MoonlightRefs.isSafeRef("Songs/Starlight.mp3"))
    }

    @Test
    fun translatesAndroidPathsRoundTrip() {
        val ref1 = MoonlightRefs.phonePathToRef("/storage/emulated/0/Moonlight/Songs/Demo.mp3")
        assertEquals("Songs/Demo.mp3", ref1)
        assertEquals("/storage/emulated/0/Moonlight/Songs/Demo.mp3", MoonlightRefs.refToPhonePath(ref1!!))

        val ref2 = MoonlightRefs.phonePathToRef("/storage/emulated/0/Novel/Audio/Chill/2AM.mp3")
        assertEquals("Audio/Chill/2AM.mp3", ref2)
        assertEquals("/storage/emulated/0/Novel/Audio/Chill/2AM.mp3", MoonlightRefs.refToPhonePath(ref2!!))

        assertNull(MoonlightRefs.refToPhonePath("../escape.mp3"))
    }
}
