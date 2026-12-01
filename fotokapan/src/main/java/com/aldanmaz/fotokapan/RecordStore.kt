package com.aldanmaz.fotokapan

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * Kayıtlar uygulamanın özel alanında (`filesDir/kayitlar`) tutulur: galeride ve diğer
 * uygulamalarda görünmez, MediaStore kullanılmaz. Dosyalara yalnızca uygulama içinden
 * ([FileProvider] üzerinden aç/paylaş) erişilir.
 */
object RecordStore {

    fun dir(context: Context): File =
        File(context.applicationContext.filesDir, "kayitlar").apply { mkdirs() }

    /** Aynı adda dosya varsa sonuna sayaç ekler. */
    fun newFile(context: Context, baseName: String, extension: String): File {
        val dir = dir(context)
        var file = File(dir, "$baseName.$extension")
        var counter = 1
        while (file.exists()) {
            file = File(dir, "${baseName}_$counter.$extension")
            counter++
        }
        return file
    }

    /** En yeni başta. */
    fun list(context: Context): List<File> =
        dir(context).listFiles()
            ?.filter { it.isFile && (it.extension == "jpg" || it.extension == "mp4") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    fun isVideo(file: File) = file.extension.equals("mp4", ignoreCase = true)

    fun mimeOf(file: File) = if (isVideo(file)) "video/mp4" else "image/jpeg"

    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L -> String.format("%.2f GB", bytes / 1024.0 / 1024.0 / 1024.0)
        bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / 1024.0 / 1024.0)
        else -> String.format("%d KB", bytes / 1024)
    }
}
