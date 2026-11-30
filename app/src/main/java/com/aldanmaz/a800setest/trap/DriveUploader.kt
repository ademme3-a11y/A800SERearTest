package com.aldanmaz.a800setest.trap

import android.content.Context
import android.net.Uri
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Kaydedilen fotoğraf/videoyu Google Drive'daki "Fotokapan" klasörüne yükler.
 *
 * Yalnızca `drive.file` yetkisi kullanılır: uygulama sadece kendi oluşturduğu dosya ve klasörleri görür.
 * İlk izin, arayüzde "Drive'a bağlan" ile alınır (bkz. [TrapActivity]); servis sonradan sessizce token alır.
 */
class DriveUploader(context: Context, private val settings: TrapSettings) {

    private val appContext = context.applicationContext
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()

    private class FolderMissing : Exception()
    private class Response(val code: Int, val body: String, val location: String?)

    /** [onResult] herhangi bir iş parçacığından çağrılabilir. */
    fun upload(uri: Uri, fileName: String, mimeType: String, onResult: (Boolean, String) -> Unit) {
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(SCOPE)))
            .build()
        Identity.getAuthorizationClient(appContext).authorize(request)
            .addOnSuccessListener { result ->
                val token = result.accessToken
                if (result.hasResolution() || token == null) {
                    onResult(false, "Drive izni yenilenmeli: uygulamayı açıp \"Drive'a bağlan\"a bas.")
                    return@addOnSuccessListener
                }
                executor.execute {
                    runCatching { doUpload(token, uri, fileName, mimeType) }
                        .onSuccess { onResult(true, "Drive'a yüklendi: $fileName") }
                        .onFailure { onResult(false, "Drive yüklenemedi: ${it.message}") }
                }
            }
            .addOnFailureListener { onResult(false, "Drive yetkisi alınamadı: ${it.message}") }
    }

    fun shutdown() = executor.shutdown()

    private fun doUpload(token: String, uri: Uri, fileName: String, mimeType: String) {
        val cached = settings.driveFolderId
        val folderId = cached.ifBlank { findOrCreateFolder(token) }
        try {
            resumableUpload(token, folderId, uri, fileName, mimeType)
        } catch (e: FolderMissing) {
            // Klasör silinmiş olabilir: yeniden bul/oluştur ve bir kez daha dene.
            settings.driveFolderId = ""
            resumableUpload(token, findOrCreateFolder(token), uri, fileName, mimeType)
        }
    }

    private fun findOrCreateFolder(token: String): String {
        val query = URLEncoder.encode(
            "name='$FOLDER_NAME' and mimeType='application/vnd.google-apps.folder' and trashed=false",
            "UTF-8"
        )
        val search = call(
            "GET",
            "https://www.googleapis.com/drive/v3/files?q=$query&fields=files(id)&pageSize=1",
            token
        )
        check(search.code in 200..299) { "klasör aranamadı (HTTP ${search.code})" }
        val files = JSONObject(search.body).getJSONArray("files")
        val id = if (files.length() > 0) {
            files.getJSONObject(0).getString("id")
        } else {
            val body = JSONObject()
                .put("name", FOLDER_NAME)
                .put("mimeType", "application/vnd.google-apps.folder")
                .toString().toByteArray()
            val created = call(
                "POST",
                "https://www.googleapis.com/drive/v3/files?fields=id",
                token,
                mapOf("Content-Type" to "application/json; charset=UTF-8"),
                body
            )
            check(created.code in 200..299) { "klasör oluşturulamadı (HTTP ${created.code})" }
            JSONObject(created.body).getString("id")
        }
        settings.driveFolderId = id
        return id
    }

    private fun resumableUpload(token: String, folderId: String, uri: Uri, fileName: String, mimeType: String) {
        val size = appContext.contentResolver.openFileDescriptor(uri, "r")
            ?.use { it.statSize } ?: error("dosya açılamadı")

        val meta = JSONObject()
            .put("name", fileName)
            .put("parents", JSONArray().put(folderId))
            .toString().toByteArray()
        val init = call(
            "POST",
            "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable",
            token,
            mapOf(
                "Content-Type" to "application/json; charset=UTF-8",
                "X-Upload-Content-Type" to mimeType,
                "X-Upload-Content-Length" to size.toString()
            ),
            meta
        )
        if (init.code == 404) throw FolderMissing()
        check(init.code in 200..299) { "yükleme başlatılamadı (HTTP ${init.code})" }
        val location = init.location ?: error("yükleme adresi alınamadı")

        val conn = URL(location).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "PUT"
            conn.connectTimeout = 20_000
            conn.readTimeout = 120_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", mimeType)
            conn.setFixedLengthStreamingMode(size)
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                conn.outputStream.use { output -> input.copyTo(output) }
            } ?: error("dosya okunamadı")
            val code = conn.responseCode
            check(code in 200..299) { "yükleme başarısız (HTTP $code)" }
        } finally {
            conn.disconnect()
        }
    }

    private fun call(
        method: String,
        url: String,
        token: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null
    ): Response {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            conn.setRequestProperty("Authorization", "Bearer $token")
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (body != null) {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return Response(code, text, conn.getHeaderField("Location"))
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/drive.file"
        private const val FOLDER_NAME = "Fotokapan"
    }
}
