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
    private val categoryVideoNames = mapOf(
        "F1" to "aurora_bg_1.mp4",
        "Anime" to "aurora_bg_2.mp4",
        "Nature" to "aurora_bg_3.mp4",
        "Night City" to "aurora_bg_4.mp4"
    )
    val localDownloadNames = listOf(
        "aurora_bg_1.mp4",
        "aurora_bg_2.mp4",
        "aurora_bg_3.mp4",
        "aurora_bg_4.mp4",
        "aurora_bg.mp4"
    )

    fun scanLocalDownloads(context: Context): Map<String, WallpaperVideo> {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val found = linkedMapOf<String, WallpaperVideo>()

        if (Build.VERSION.SDK_INT < 29) {
            val filesByName = downloads.listFiles()?.associateBy { it.name.lowercase() }
            localDownloadNames.forEach { name ->
                val file = File(downloads, name).takeIf { it.isFile && it.canRead() }
                    ?: filesByName?.get(name)?.takeIf { it.isFile && it.canRead() }
                    ?: return@forEach
                found[name] = WallpaperVideo(
                    file.name.substringBeforeLast('.'),
                    Uri.fromFile(file),
                    categoryFor(file.name)
                )
            }
            return found
        }

        val pathColumn = MediaStore.MediaColumns.RELATIVE_PATH
        val placeholders = localDownloadNames.joinToString(",") { "?" }
        val selection =
            "${MediaStore.Video.Media.DISPLAY_NAME} COLLATE NOCASE IN ($placeholders) AND $pathColumn = ?"
        val selectionArgs = localDownloadNames.toTypedArray() + "${downloads.name}/"
        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                pathColumn
            ),
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIndex) ?: continue
                val normalizedName = name.lowercase()
                if (normalizedName !in localDownloadNames) continue
                val uri = Uri.withAppendedPath(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    cursor.getLong(idIndex).toString()
                )
                found[normalizedName] =
                    WallpaperVideo(name.substringBeforeLast('.'), uri, categoryFor(name))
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
                    WallpaperVideo(
                        child.nameWithoutExtension,
                        Uri.fromFile(child),
                        categoryFor(relative)
                    )
            }
        }
    }

    private fun categoryFor(path: String): String {
        val name = path.substringAfterLast('/').substringAfterLast('\\')
        val normalizedName = name.lowercase()
        categoryVideoNames.entries.firstOrNull { (_, fileName) ->
            normalizedName == fileName.lowercase()
        }?.let {
            return it.key
        }
        return categories.drop(1).firstOrNull { category ->
            path.split('/', '\\').any { it.equals(category, ignoreCase = true) }
        } ?: "All"
    }
}
