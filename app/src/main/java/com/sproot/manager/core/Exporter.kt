package com.sproot.manager.core

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

object Exporter {

    private const val SUB_DIR = "SPRoot"

    data class Exported(val displayPath: String, val absolutePath: String, val bytes: Long)

    fun needsLegacyStoragePermission(context: Context): Boolean =
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED

    fun deleteExported(context: Context, exported: Exported): Boolean {
        return if (exported.absolutePath.startsWith("content:")) {
            runCatching {
                context.contentResolver.delete(
                    android.net.Uri.parse(exported.absolutePath),
                    null,
                    null,
                ) > 0
            }.getOrDefault(false)
        } else {
            File(exported.absolutePath).delete()
        }
    }

    fun exportToDownloads(context: Context, source: File, displayName: String): Exported {
        require(source.isFile) { "待导出文件不存在：${source.absolutePath}" }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportViaMediaStore(context, source, displayName)
        } else {
            exportLegacy(source, displayName)
        }
    }

    private fun exportViaMediaStore(context: Context, source: File, displayName: String): Exported {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$SUB_DIR")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("MediaStore 拒绝创建 Downloads/$SUB_DIR/$displayName（可能是系统限制）")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                source.inputStream().use { input -> input.copyTo(out) }
            } ?: throw IllegalStateException("无法打开 MediaStore 输出流：$uri")
            val published = resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            check(published > 0) { "MediaStore 未能发布产物（IS_PENDING=0 更新 0 行）" }
            val path = "${Environment.DIRECTORY_DOWNLOADS}/$SUB_DIR/$displayName"
            AppLog.info("Export", "产物已导出到 $path")
            return Exported(path, uri.toString(), source.length())
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    private fun exportLegacy(source: File, displayName: String): Exported {
        @Suppress("DEPRECATION")
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = File(downloads, SUB_DIR).apply { mkdirs() }
        val target = File(dir, displayName)
        val tmp = File(dir, ".${displayName}.${System.nanoTime()}.part")
        try {
            source.inputStream().use { input ->
                java.io.FileOutputStream(tmp).use { out ->
                    input.copyTo(out)
                    out.flush()
                    out.fd.sync()
                }
            }
            check(tmp.length() == source.length()) { "导出临时文件长度不符" }
            java.nio.file.Files.move(
                tmp.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            )
        } finally {
            if (tmp.exists()) tmp.delete()
        }
        AppLog.info("Export", "产物已导出到 ${target.absolutePath}")
        return Exported(target.absolutePath, target.absolutePath, target.length())
    }
}
