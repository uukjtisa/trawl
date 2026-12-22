package com.junkfood.seal.util

// Modified by the Trawl project on 2026-08-25 (GPL-3.0 section 5(a)).
// Changes: download and private directories renamed SealPlus -> Trawl. Safe to change
// outright rather than migrate: the applicationId changed too, so every install is new.
// Modified 2026-12-22: a download opens in Filet by its real path when Filet is installed.

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.annotation.CheckResult
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.junkfood.seal.App
import com.junkfood.seal.App.Companion.context
import com.junkfood.seal.R
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.internal.closeQuietly

const val AUDIO_REGEX = "(mp3|aac|opus|m4a)$"
const val THUMBNAIL_REGEX = "\\.(jpg|png)$"
const val SUBTITLE_REGEX = "\\.(lrc|vtt|srt|ass|json3|srv.|ttml)$"
private const val PRIVATE_DIRECTORY_SUFFIX = ".Trawl"

object FileUtil {
    private val TEMP_SUFFIXES =
        listOf(
            ".part",
            ".ytdl",
            ".aria2",
            ".tmp",
            ".temp",
            ".partial",
            ".download",
            ".info.json",
        )

    fun openFileFromResult(downloadResult: Result<List<String>>) {
        val filePaths = downloadResult.getOrNull()
        if (filePaths.isNullOrEmpty()) return
        openFile(filePaths.first()) {
            App.applicationScope.launch(Dispatchers.Main) {
                context.makeToast(R.string.file_unavailable)
            }
        }
    }

    inline fun openFile(path: String, onFailureCallback: (Throwable) -> Unit) =
        path
            .runCatching {
                createIntentForOpeningFile(this)?.run { context.startActivity(this) }
                    ?: throw Exception()
            }
            .onFailure { onFailureCallback(it) }

    private fun createIntentForFile(path: String?): Intent? {
        if (path == null) return null

        val uri =
            path
                .runCatching {
                    DocumentFile.fromSingleUri(context, Uri.parse(path)).run {
                        if (this?.exists() == true) {
                            this.uri
                        } else if (File(this@runCatching).exists()) {
                            FileProvider.getUriForFile(
                                context,
                                context.getFileProvider(),
                                File(this@runCatching),
                            )
                        } else null
                    }
                }
                .getOrNull() ?: return null

        return Intent().apply {
            flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            data = uri
        }
    }

    /** Release first; his own phone runs the debug one. Both are declared in the manifest. */
    private val FILET_PACKAGES = listOf("dev.niccc2007.filet", "dev.niccc2007.filet.debug")

    /**
     * Opens the file in Filet by its real path on disk, not through a content:// share: a share
     * has the other app copy the file into its cache and show the copy, away from the folder the
     * download is in. Filet lands in that folder with the file open.
     *
     * Null when Filet is not installed, or when Filet could not read the path itself: anything
     * under Android/data or in Trawl's own storage is private to Trawl.
     */
    private fun createFiletIntent(path: String): Intent? {
        val file = File(realPathOf(path) ?: return null)
        val absolute = file.absolutePath
        if (!absolute.startsWith("/storage/") || "/Android/data/" in absolute || !file.exists()) {
            return null
        }
        return FILET_PACKAGES.firstNotNullOfOrNull { pkg ->
            Intent()
                .setClassName(pkg, "dev.niccc2007.filet.MainActivity")
                .putExtra("filet.target", "local://$absolute")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                // Not Intent.resolveActivity(): for a named class that returns the name without
                // looking, so an app that is not installed passes and nothing opens.
                .takeIf { context.packageManager.resolveActivity(it, 0) != null }
        }
    }

    /** The path behind an SD card's document URI, or [path] itself when it already is one. */
    private fun realPathOf(path: String): String? {
        if (!path.startsWith("content://")) return path
        val uri = Uri.parse(path)
        if (uri.authority != "com.android.externalstorage.documents") return null
        val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        val volume = id.substringBefore(':')
        val rest = id.substringAfter(':', "")
        return if (volume == "primary") {
            File(Environment.getExternalStorageDirectory(), rest).path
        } else "/storage/$volume/$rest"
    }

    fun createIntentForOpeningFile(path: String?): Intent? =
        path?.let(::createFiletIntent) ?: createIntentForFile(path)?.let {
            it.apply {
                action = (Intent.ACTION_VIEW)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

    fun createIntentForSharingFile(path: String?): Intent? =
        createIntentForFile(path)?.apply {
            action = Intent.ACTION_SEND
            putExtra(Intent.EXTRA_STREAM, data)
            val mimeType = data?.let { context.contentResolver.getType(it) } ?: "media/*"
            setDataAndType(this.data, mimeType)
            clipData = ClipData(null, arrayOf(mimeType), ClipData.Item(data))
        }

    fun Context.getFileProvider() = "$packageName.provider"

    fun String.getFileSize(): Long =
        this.run {
            val length = File(this).length()
            if (length == 0L) DocumentFile.fromSingleUri(context, Uri.parse(this))?.length() ?: 0L
            else length
        }

    fun String.getFileName(): String =
        this.run {
            File(this).nameWithoutExtension.ifEmpty {
                DocumentFile.fromSingleUri(context, Uri.parse(this))?.name ?: "video"
            }
        }

    fun deleteFile(path: String) =
        path.runCatching {
            if (!File(path).delete()) DocumentFile.fromSingleUri(context, Uri.parse(this))?.delete()
        }

    @CheckResult
    /**
     * Registers what was just downloaded with MediaStore and returns the files it found.
     *
     * [altKey] is a second, independent way to recognise the file -- normally the video id, which
     * appears in the filename and, unlike a title, is never altered by filename sanitising. It
     * exists because when this match came back empty the download still reported success while
     * producing no gallery entry, no playable path and no history row: a silent failure that
     * looked like four unrelated bugs.
     */
    fun scanFileToMediaLibraryPostDownload(
        title: String,
        downloadDir: String,
        altKey: String? = null,
    ): List<String> =
        File(downloadDir)
            .walkTopDown()
            .filter {
                it.isFile &&
                    (it.absolutePath.contains(title) ||
                        (altKey != null && it.absolutePath.contains(altKey)))
            }
            .map { it.absolutePath }
            .toMutableList()
            .apply {
                MediaScannerConnection.scanFile(context, this.toList().toTypedArray(), null, null)
                removeAll {
                    it.contains(Regex(THUMBNAIL_REGEX)) || it.contains(Regex(SUBTITLE_REGEX))
                }
            }

    /** Tells the gallery and the music library about files Trawl wrote itself. */
    fun scanFiles(paths: List<String>) =
        MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null)

    fun scanDownloadDirectoryToMediaLibrary(downloadDir: String) =
        File(downloadDir)
            .walkTopDown()
            .filter { it.isFile }
            .map { it.absolutePath }
            .run {
                MediaScannerConnection.scanFile(context, this.toList().toTypedArray(), null, null)
            }

    @CheckResult
    fun moveFilesToSdcard(tempPath: File, sdcardUri: String): Result<List<String>> {
        val uriList = mutableListOf<String>()
        val destDir =
            Uri.parse(sdcardUri).run {
                DocumentsContract.buildDocumentUriUsingTree(
                    this,
                    DocumentsContract.getTreeDocumentId(this),
                )
            }
        val res =
            tempPath.runCatching {
                walkTopDown().forEach {
                    if (it.isDirectory) return@forEach
                    val mimeType =
                        MimeTypeMap.getSingleton().getMimeTypeFromExtension(it.extension) ?: "*/*"

                    val destUri =
                        DocumentsContract.createDocument(
                            context.contentResolver,
                            destDir,
                            mimeType,
                            it.name,
                        ) ?: return@forEach

                    val inputStream = it.inputStream()
                    val outputStream =
                        context.contentResolver.openOutputStream(destUri) ?: return@forEach
                    inputStream.copyTo(outputStream)
                    inputStream.closeQuietly()
                    outputStream.closeQuietly()
                    uriList.add(destUri.toString())
                }
                uriList
            }
        tempPath.deleteRecursively()
        return res
    }

    fun clearTempFiles(downloadDir: File): Int {
        var count = 0
        downloadDir.walkTopDown().forEach {
            if (it.isFile && !it.isHidden) {
                if (it.delete()) count++
            }
        }
        return count
    }

    fun deleteTempFilesByBaseName(baseName: String): Int {
        val safeName = baseName.trim()
        if (safeName.length < 3) return 0
        val tempDir = getExternalTempDir()
        var count = 0
        tempDir.walkTopDown().forEach {
            if (matchesTempBaseName(it.name, safeName)) {
                if (it.isDirectory) {
                    if (it.deleteRecursively()) count++
                } else if (shouldDeleteTempFile(it.name) && it.delete()) {
                    count++
                }
            }
        }
        return count
    }

    fun deleteTempFilesForTask(baseName: String, videoId: String?): Int {
        val safeId = videoId?.trim().orEmpty()
        var count = 0
        if (safeId.isNotEmpty()) {
            val idDir = getExternalTempDir().resolve(safeId)
            if (idDir.exists() && idDir.deleteRecursively()) {
                count++
            }
            return count
        }
        return deleteTempFilesByBaseName(baseName)
    }

    private fun matchesTempBaseName(name: String, baseName: String): Boolean {
        val prefixMatch = name.startsWith(baseName, ignoreCase = true)
        if (!prefixMatch) return false
        if (name.length == baseName.length) return true
        val next = name[baseName.length]
        return next == '.' || next == '_' || next == '-' || next == ' ' || next == '[' || next == '('
    }

    private fun shouldDeleteTempFile(name: String): Boolean {
        if (TEMP_SUFFIXES.any { suffix -> name.endsWith(suffix, ignoreCase = true) }) return true
        val lowerName = name.lowercase()
        return lowerName.contains(".part") ||
            lowerName.contains(".ytdl") ||
            lowerName.contains(".aria2")
    }

    fun Context.getConfigDirectory(): File = cacheDir

    fun Context.getConfigFile(suffix: String = "") = File(getConfigDirectory(), "config$suffix.txt")

    fun Context.getCookiesFile() = File(getConfigDirectory(), "cookies.txt")

    fun getExternalTempDir() =
        File(getExternalDownloadDirectory(), "tmp").apply {
            mkdirs()
            createEmptyFile(".nomedia")
        }

    fun getExternalTempDir(child: String?): File =
        getExternalTempDir().run {
            child?.takeIf { it.isNotBlank() }?.let { resolve(it).also { dir -> dir.mkdirs() } }
                ?: this
        }

    fun Context.getSdcardTempDir(child: String?): File =
        getExternalTempDir().run { child?.let { resolve(it) } ?: this }

    fun Context.getArchiveFile(): File = filesDir.createEmptyFile("archive.txt").getOrThrow()

    fun Context.getInternalTempDir() = File(filesDir, "tmp")

    internal fun getExternalDownloadDirectory() =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Trawl")
            .also { it.mkdirs() }

    fun getDocsDirectory(): File =
        File(getExternalDownloadDirectory(), "docs").also { it.mkdirs() }

    internal fun getExternalPrivateDownloadDirectory() =
        File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            PRIVATE_DIRECTORY_SUFFIX,
        )

    fun getHiddenPrivateDirectory(): File =
        File(getExternalDownloadDirectory(), ".private").also {
            it.mkdirs()
            // .nomedia tells gallery apps not to index anything in this folder
            File(it, ".nomedia").apply { if (!exists()) createNewFile() }
        }

    fun File.createEmptyFile(fileName: String): Result<File> =
        this.runCatching {
            mkdirs()
            resolve(fileName).also { file ->
                if (!file.exists() && !file.createNewFile()) {
                    throw java.io.IOException("Failed to create file: ${file.absolutePath}")
                }
            }
        }.onFailure { it.printStackTrace() }

    fun writeContentToFile(content: String, file: File): File = file.apply { writeText(content) }

    fun isPrimaryStorageUri(treeUri: Uri): Boolean {
        val path = treeUri.path ?: return false
        return path.contains("primary:")
    }

    fun getRealPath(treeUri: Uri): String {
        val path: String = treeUri.path.toString()
        return if (path.contains("primary:")) {
            val last: String = path.split("primary:").last()
            Environment.getExternalStorageDirectory().absolutePath + "/$last"
        } else {
            Log.w(TAG, "Non-primary URI path: $path — caller should use DocumentFile API")
            context.makeToast(R.string.directory_not_supported)
            getExternalDownloadDirectory().absolutePath
        }
    }

    private const val TAG = "FileUtil"
}
