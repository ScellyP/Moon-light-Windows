package com.scell.moonlight.library

import com.scell.moonlight.model.Playlist
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Portable ZIP backup & restore compatible with Moonlight Android's SongBackup.kt.
 * Layout:
 *  - backup-manifest.json
 *  - songs/<filename>
 *  - playlists/<filename>
 *  - playlist-covers/<filename>
 *  - favorites.txt, recents.txt, settings.txt, downloads.txt, compose-settings.json, song-edits.json
 */
object BackupManager {
    private val AUDIO_EXTS = setOf("mp3", "m4a", "aac", "opus", "ogg", "flac", "wav")
    private val ROOT_TEXT_FILES = listOf(
        "settings.txt",
        "downloads.txt",
        "favorites.txt",
        "recents.txt",
        "compose-settings.json",
        "song-edits.json",
    )

    data class BackupResult(
        val archive: File,
        val songCount: Int,
        val playlistCount: Int,
        val coverCount: Int,
    )

    data class RestoreResult(
        val songCount: Int,
        val playlistCount: Int,
        val coverCount: Int,
        val metadataCount: Int,
        val restoredComposeSettings: Boolean,
    )

    data class SharePlaylistResult(
        val archive: File,
        val playlistName: String,
        val songCount: Int,
    )

    fun defaultDownloadsDir(): File = File(System.getProperty("user.home"), "Downloads")

    fun uniqueDownloadFile(
        baseName: String,
        extension: String,
        downloadsDir: File = defaultDownloadsDir(),
    ): File {
        downloadsDir.mkdirs()
        val ext = extension.trimStart('.')
        val safeBase = baseName
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+"), "_")
            .trim(' ', '.')
            .ifBlank { "playlist" }
            .take(80)
        var dest = File(downloadsDir, if (ext.isEmpty()) safeBase else "$safeBase.$ext")
        var suffix = 2
        while (dest.exists()) {
            dest = File(
                downloadsDir,
                if (ext.isEmpty()) "$safeBase ($suffix)" else "$safeBase ($suffix).$ext",
            )
            suffix++
        }
        return dest
    }

    fun defaultBackupFile(downloadsDir: File = defaultDownloadsDir()): File {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return File(downloadsDir, "moonlight-backup-$stamp.zip")
    }

    fun sharePlaylistZip(
        libraryRoot: File,
        playlist: Playlist,
        downloadsDir: File = defaultDownloadsDir(),
        onProgress: (String) -> Unit = {},
    ): Result<SharePlaylistResult> {
        return try {
            val lib = SongLibrary(libraryRoot)
            val resolvedSongs = playlist.songs.mapNotNull { ps ->
                lib.fileFor(ps.ref)?.takeIf { it.isFile }
            }.distinctBy { it.canonicalPath }

            if (resolvedSongs.isEmpty()) {
                return Result.failure(IllegalStateException("No local songs found in \"${playlist.name}\"."))
            }

            val dest = uniqueDownloadFile(playlist.name, "zip", downloadsDir)
            val tmp = File(downloadsDir, ".${dest.name}.tmp")

            val createdAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date())

            val manifest = JSONObject()
                .put("app", "Moonlight")
                .put("format", "moonlight-playlist-zip")
                .put("version", 1)
                .put("playlistId", playlist.id)
                .put("playlistName", playlist.name)
                .put("songCount", resolvedSongs.size)
                .put("createdAt", createdAt)

            val playlistFile = File(File(libraryRoot, "playlists"), "${playlist.id}.json")
            val coverFile = File(File(libraryRoot, "playlist-covers"), "${playlist.id}.jpg")
                .takeIf { it.isFile }
                ?: File(File(libraryRoot, "playlist-covers"), "${playlist.id}.png").takeIf { it.isFile }

            val usedSongNames = HashSet<String>()
            ZipOutputStream(FileOutputStream(tmp).buffered()).use { zos ->
                zos.setLevel(1)
                zos.putNextEntry(ZipEntry("share-manifest.json"))
                zos.write(manifest.toString(2).toByteArray(Charsets.UTF_8))
                zos.closeEntry()

                for ((idx, song) in resolvedSongs.withIndex()) {
                    if (idx % 5 == 0) onProgress("Packing ${idx + 1}/${resolvedSongs.size}: ${song.name}...")
                    var entryFileName = song.name
                    var n = 2
                    while (!usedSongNames.add(entryFileName.lowercase(Locale.ROOT))) {
                        val stem = song.nameWithoutExtension
                        val ext = song.extension
                        entryFileName = if (ext.isNotEmpty()) "$stem ($n).$ext" else "$stem ($n)"
                        n++
                    }
                    writeFileEntry(zos, "songs/$entryFileName", song)
                }

                if (playlistFile.isFile) {
                    writeFileEntry(zos, "playlists/${playlistFile.name}", playlistFile)
                }
                if (coverFile != null) {
                    writeFileEntry(zos, "playlist-covers/${coverFile.name}", coverFile)
                }
            }

            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            Result.success(SharePlaylistResult(dest, playlist.name, resolvedSongs.size))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun createBackup(
        libraryRoot: File,
        destinationZip: File,
        onProgress: (String) -> Unit = {},
    ): Result<BackupResult> {
        return try {
            destinationZip.parentFile?.mkdirs()
            val tmp = File(destinationZip.parentFile, ".${destinationZip.name}.tmp")
            val songsDir = File(libraryRoot, "Songs")
            val songs = songsDir.listFiles()?.filter { f ->
                f.isFile && !f.name.startsWith(".") && !f.name.endsWith(".tmp", true) &&
                    f.extension.lowercase(Locale.ROOT) in AUDIO_EXTS
            }.orEmpty().sortedBy { it.name.lowercase(Locale.ROOT) }

            val playlistsDir = File(libraryRoot, "playlists")
            val playlists = playlistsDir.listFiles()?.filter { f ->
                f.isFile && f.extension.equals("json", true) && !f.name.endsWith(".bak", true)
            }.orEmpty().sortedBy { it.name.lowercase(Locale.ROOT) }

            val coversDir = File(libraryRoot, "playlist-covers")
            val covers = coversDir.listFiles()?.filter { f ->
                f.isFile && !f.name.startsWith(".")
            }.orEmpty().sortedBy { it.name.lowercase(Locale.ROOT) }

            val createdAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date())

            val manifest = JSONObject()
                .put("app", "Moonlight")
                .put("format", "moonlight-backup")
                .put("version", 1)
                .put("createdAt", createdAt)
                .put("songCount", songs.size)
                .put("playlistCount", playlists.size)

            ZipOutputStream(FileOutputStream(tmp).buffered()).use { zos ->
                zos.setLevel(1)
                zos.putNextEntry(ZipEntry("backup-manifest.json"))
                zos.write(manifest.toString(2).toByteArray(Charsets.UTF_8))
                zos.closeEntry()

                for ((idx, song) in songs.withIndex()) {
                    if (idx % 10 == 0) onProgress("Packing song ${idx + 1}/${songs.size}...")
                    writeFileEntry(zos, "songs/${song.name}", song)
                }
                for (pl in playlists) {
                    writeFileEntry(zos, "playlists/${pl.name}", pl)
                }
                for (cov in covers) {
                    writeFileEntry(zos, "playlist-covers/${cov.name}", cov)
                }
                for (metaName in ROOT_TEXT_FILES) {
                    val f = File(libraryRoot, metaName)
                    if (f.isFile && f.length() > 0L) {
                        writeFileEntry(zos, metaName, f)
                    }
                }
            }

            if (destinationZip.exists()) destinationZip.delete()
            if (!tmp.renameTo(destinationZip)) {
                tmp.copyTo(destinationZip, overwrite = true)
                tmp.delete()
            }
            Result.success(BackupResult(destinationZip, songs.size, playlists.size, covers.size))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun restoreBackup(
        zipFile: File,
        libraryRoot: File,
        onProgress: (String) -> Unit = {},
    ): Result<RestoreResult> {
        if (!zipFile.isFile) return Result.failure(IllegalArgumentException("Backup file does not exist."))
        return try {
            libraryRoot.mkdirs()
            val songsDir = File(libraryRoot, "Songs").apply { mkdirs() }
            val playlistsDir = File(libraryRoot, "playlists").apply { mkdirs() }
            val coversDir = File(libraryRoot, "playlist-covers").apply { mkdirs() }

            var songCount = 0
            var playlistCount = 0
            var coverCount = 0
            var metadataCount = 0
            var restoredSettings = false

            ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val name = entry.name.replace('\\', '/')
                    if (entry.isDirectory || name.contains("..")) continue

                    val target: File? = when {
                        name.startsWith("songs/") -> safeChild(songsDir, name.removePrefix("songs/"))
                            ?.also { songCount++ }
                        name.startsWith("playlists/") -> safeChild(playlistsDir, name.removePrefix("playlists/"))
                            ?.also { playlistCount++ }
                        name.startsWith("playlist-covers/") -> safeChild(coversDir, name.removePrefix("playlist-covers/"))
                            ?.also { coverCount++ }
                        name in ROOT_TEXT_FILES -> safeChild(libraryRoot, name)?.also {
                            metadataCount++
                            if (name == SettingsMirror.FILE_NAME) restoredSettings = true
                        }
                        else -> null
                    }
                    if (target != null) {
                        onProgress("Restoring ${target.name}...")
                        val tmp = File(target.parentFile, ".${target.name}.restore.part")
                        tmp.outputStream().buffered().use { out -> zis.copyTo(out) }
                        if (target.exists()) target.delete()
                        if (!tmp.renameTo(target)) {
                            tmp.copyTo(target, overwrite = true)
                            tmp.delete()
                        }
                    }
                }
            }
            Result.success(RestoreResult(songCount, playlistCount, coverCount, metadataCount, restoredSettings))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun safeChild(parent: File, relativeName: String): File? {
        if (relativeName.isBlank() || relativeName.contains('/') || relativeName.contains('\\') || relativeName.contains("..")) {
            return null
        }
        val child = File(parent, relativeName)
        return if (child.toPath().normalize().startsWith(parent.toPath().normalize())) child else null
    }

    private fun writeFileEntry(zos: ZipOutputStream, entryName: String, file: File) {
        zos.putNextEntry(ZipEntry(entryName))
        file.inputStream().buffered().use { it.copyTo(zos) }
        zos.closeEntry()
    }
}
