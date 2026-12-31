package com.aurora.launcher

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

data class WallpaperVideo(val title: String, val uri: Uri, val category: String)

object WallpaperLibrary {
    val categories = listOf("All", "F1", "Anime", "Night City", "Nature")

    @Suppress("DEPRECATION")
    fun downloadWallpaper(index: Int): WallpaperVideo? {
        if (index !in 0..2) return null
        val directory = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val expectedName = "aurora_bg_${index + 1}.mp4"
        val expectedFile = File(directory, expectedName)
        val file = when {
            expectedFile.isFile && expectedFile.canRead() -> expectedFile
            index == 0 -> File(directory, "aurora_bg.mp4")
                .takeIf { it.isFile && it.canRead() }
            else -> null
        } ?: return null
        return WallpaperVideo(
            title = file.nameWithoutExtension,
            uri = Uri.fromFile(file),
            category = "All"
        )
    }

    fun scan(context: Context): List<WallpaperVideo> {
        val found = linkedMapOf<String, WallpaperVideo>()
        val root = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "wallpapers"
        )
        scanDirectory(root, root, found)
        if (found.isNotEmpty()) return found.values.sortedBy { it.title.lowercase() }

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
        val wallpaperFiles = linkedMapOf<String, WallpaperVideo>()
        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            columns,
            null,
            null,
            "${MediaStore.Video.Media.DISPLAY_NAME} COLLATE NOCASE ASC"
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val pathIndex = cursor.getColumnIndex(pathColumn)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIndex) ?: continue
                val path = if (pathIndex >= 0) cursor.getString(pathIndex).orEmpty() else ""
                val uri = Uri.withAppendedPath(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    cursor.getLong(idIndex).toString()
                )
                val item = WallpaperVideo(name, uri, categoryFor("$path/$name"))
                if (path.contains("Pictures/wallpapers", ignoreCase = true)) {
                    wallpaperFiles[uri.toString()] = item
                } else {
                    found[uri.toString()] = item
                }
            }
        }
        val selected = if (wallpaperFiles.isNotEmpty()) wallpaperFiles.values else found.values
        return selected.sortedBy { it.title.lowercase() }
    }

    private fun scanDirectory(
        directory: File,
        root: File,
        destination: MutableMap<String, WallpaperVideo>
    ) {
        val children = directory.listFiles() ?: return
        children.sortedBy { it.name.lowercase() }.forEach { child ->
            if (child.isDirectory) {
                scanDirectory(child, root, destination)
            } else if (child.isFile && child.canRead() &&
                child.extension.lowercase() in setOf("mp4", "mkv", "webm", "mov")
            ) {
                val relative = child.relativeTo(root).invariantSeparatorsPath
                destination[child.toURI().toString()] =
                    WallpaperVideo(child.nameWithoutExtension, Uri.fromFile(child), categoryFor(relative))
            }
        }
    }

    private fun categoryFor(path: String): String =
        categories.drop(1).firstOrNull { category ->
            path.split('/', '\\').any { it.equals(category, ignoreCase = true) }
        } ?: "All"
}
