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
    val fileName: String = title
)

object WallpaperLibrary {
    val categories = listOf("All", "F1", "Anime", "Night City", "Nature")
    private val categoryVideoNames = mapOf(
        "F1" to "aurora_bg_1.mp4",
        "Anime" to "aurora_bg_2.mp4",
        "Nature" to "aurora_bg_3.mp4",
        "Night City" to "aurora_bg_4.mp4"
    )
    fun categoryFileName(category: String): String? = categoryVideoNames[category]

    fun scanLocalDownloads(context: Context): Map<String, WallpaperVideo> {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val picturesWallpapers = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "wallpapers"
        )
        val roots = listOf(downloads, picturesWallpapers)
        val found = linkedMapOf<String, WallpaperVideo>()

        if (Build.VERSION.SDK_INT < 29) {
            roots.forEach { root ->
                scanMp4Directory(root, root, found)
            }
            return found
        }

        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH
            ),
            null,
            null,
            null
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val pathIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIndex) ?: continue
                val relativePath = cursor.getString(pathIndex).orEmpty()
                val normalizedPath = relativePath.lowercase()
                if (!name.lowercase().endsWith(".mp4") ||
                    !(normalizedPath.startsWith("download/") ||
                        normalizedPath.startsWith("pictures/wallpapers/"))
                ) continue
                val uri = Uri.withAppendedPath(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    cursor.getLong(idIndex).toString()
                )
                found[uri.toString()] =
                    WallpaperVideo(
                        name.substringBeforeLast('.'),
                        uri,
                        categoryFor("$relativePath$name"),
                        name
                    )
            }
        }
        return found
    }

    fun scan(context: Context): List<WallpaperVideo> {
        val found = linkedMapOf<String, WallpaperVideo>()
        val root = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "wallpapers"
        )
        scanDirectory(root, root, found)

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
        return (found.values + wallpaperFiles.values).distinctBy { it.uri }
            .sortedBy { it.title.lowercase() }
    }

    private fun scanMp4Directory(
        directory: File,
        root: File,
        destination: MutableMap<String, WallpaperVideo>
    ) {
        val children = directory.listFiles() ?: return
        children.sortedBy { it.name.lowercase() }.forEach { child ->
            if (child.isDirectory) {
                scanMp4Directory(child, root, destination)
            } else if (child.isFile && child.canRead() && child.name.lowercase().endsWith(".mp4")) {
                val relative = child.relativeTo(root).invariantSeparatorsPath
                val uri = Uri.fromFile(child)
                destination[uri.toString()] = WallpaperVideo(
                    child.nameWithoutExtension,
                    uri,
                    categoryFor(relative),
                    child.name
                )
            }
        }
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
                    WallpaperVideo(
                        child.nameWithoutExtension,
                        Uri.fromFile(child),
                        categoryFor(relative),
                        child.name
                    )
            }
        }
    }

    private fun categoryFor(path: String): String {
        val name = path.substringAfterLast('/').substringAfterLast('\\')
        categoryVideoNames.entries.firstOrNull { (_, fileName) ->
            name.lowercase() == fileName.lowercase()
        }?.let {
            return it.key
        }
        return categories.drop(1).firstOrNull { category ->
            path.split('/', '\\').any { it.equals(category, ignoreCase = true) }
        } ?: "All"
    }
}
