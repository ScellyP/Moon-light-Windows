package com.scell.moonlight.desktop.downloader

import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals

class ToolPathsTest {
    @Test
    fun resolvesDefaultMusicMoonlightRootAndToolsDir() {
        val root = ToolPaths.defaultLibraryRoot("C:\\Users\\Demo")
        assertEquals(Paths.get("C:\\Users\\Demo", "Music", "Moonlight"), root)
        assertEquals(root.resolve("tools"), ToolPaths.libraryToolsDir(root))
    }
}
