package com.aurora.launcher

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

data class WallpaperVideo(
    val title: String,
    val uri: Uri,
    val category: String,
    val fileName: String
)

object WallpaperLibrary {
    val categories = listOf("All", "F1", "Anime", "Night City", "Nature")

    @Suppress("DEPRECATION")
    fun downloadWallpaper(index: Int): WallpaperVideo? {
        if (index !in 0..3) return null
        val directory = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val expectedName = "aurora_bg_${index + 1}.mp4"
        val file = directory.listFiles()?.firstOrNull {
            it.isFile && it.canRead() && it.name.equals(expectedName, ignoreCase = true)
        } ?: return null
        return videoForFile(file)
    }

    @Suppress("DEPRECATION")
    fun scan(context: Context): List<WallpaperVideo> {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val pictures = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "wallpapers"
        )
        val found = linkedMapOf<String, WallpaperVideo>()
        scanDirectory(downloads, found)
        scanDirectory(pictures, found)

        val pathColumn = if (Build.VERSION.SDK_INT >= 29) {
            MediaStore.MediaColumns.RELATIVE_PATH
        } else {
            MediaStore.Video.Media.DATA
        }
        val columns = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            pathColumn
        )
        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            columns,
            null,
            null,
            "${MediaStore.Video.Media.DISPLAY_NAME} COLLATE NOCASE ASC"
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val pathIndex = cursor.getColumnIndexOrThrow(pathColumn)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIndex) ?: continue
                if (!name.endsWith(".mp4", ignoreCase = true)) continue
                val path = cursor.getString(pathIndex).orEmpty()
                val file = matchingFile(path, name, downloads, pictures) ?: continue
                val uri = Uri.withAppendedPath(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    cursor.getLong(idIndex).toString()
                )
                val key = fileKey(file)
                found[key] = videoForName(uri, name)
            }
        }
        return found.values.sortedBy { it.fileName.lowercase() }
    }

    @Suppress("DEPRECATION")
    private fun matchingFile(
        path: String,
        name: String,
        downloads: File,
        pictures: File
    ): File? {
        val pathFile = File(path)
        val absolutePath = if (pathFile.isAbsolute) {
            pathFile
        } else {
            File(Environment.getExternalStorageDirectory(), path)
        }
        val candidate = if (pathFile.isAbsolute && pathFile.name.equals(name, ignoreCase = true)) {
            pathFile
        } else {
            File(absolutePath, name)
        }
        return candidate.takeIf { it.absolutePath.isWithin(downloads) || it.absolutePath.isWithin(pictures) }
    }

    private fun scanDirectory(
        directory: File,
        destination: MutableMap<String, WallpaperVideo>
    ) {
        val children = directory.listFiles() ?: return
        children.sortedBy { it.name.lowercase() }.forEach { child ->
            if (child.isDirectory) {
                scanDirectory(child, destination)
            } else if (child.isFile && child.canRead() &&
                child.name.endsWith(".mp4", ignoreCase = true)
            ) {
                val key = fileKey(child)
                destination[key] = videoForName(Uri.fromFile(child), child.name)
            }
        }
    }

    private fun videoForFile(file: File): WallpaperVideo =
        videoForName(Uri.fromFile(file), file.name)

    private fun videoForName(uri: Uri, fileName: String): WallpaperVideo =
        WallpaperVideo(
            title = fileName.substringBeforeLast('.'),
            uri = uri,
            category = categoryFor(fileName),
            fileName = fileName
        )

    private fun categoryFor(fileName: String): String = when (fileName.lowercase()) {
        "aurora_bg_1.mp4" -> "F1"
        "aurora_bg_2.mp4" -> "Anime"
        "aurora_bg_3.mp4" -> "Nature"
        "aurora_bg_4.mp4" -> "Night City"
        else -> "All"
    }

    fun expectedFileName(category: String): String? = when (category) {
        "F1" -> "aurora_bg_1.mp4"
        "Anime" -> "aurora_bg_2.mp4"
        "Nature" -> "aurora_bg_3.mp4"
        "Night City" -> "aurora_bg_4.mp4"
        else -> null
    }

    private fun fileKey(file: File): String =
        file.absolutePath.replace('\\', '/').lowercase()

    private fun String.isWithin(directory: File): Boolean {
        val rootPath = directory.absolutePath.trimEnd('/', '\\') + File.separator
        return startsWith(rootPath, ignoreCase = true)
    }
}
