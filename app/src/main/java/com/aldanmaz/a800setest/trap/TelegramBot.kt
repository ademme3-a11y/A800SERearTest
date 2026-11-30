package com.aldanmaz.a800setest.trap

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Telegram Bot API için küçük, bağımlılıksız istemci. Tüm çağrılar bloklayıcıdır;
 * ana iş parçacığından çağrılmamalıdır.
 */
class TelegramBot(private val token: String) {

    class Update(val id: Long, val chatId: Long, val text: String)

    /** Hata mesajlarında bot token'ının sızmaması için. */
    fun safeMessage(error: Throwable): String =
        (error.message ?: error.javaClass.simpleName).replace(token, "***")

    fun sendMessage(chatId: Long, text: String) {
        json("sendMessage", JSONObject().put("chat_id", chatId).put("text", text))
    }

    /** @return gönderilen mesajın id'si */
    fun sendPhoto(chatId: Long, caption: String, size: Long, writer: (OutputStream) -> Unit): Long {
        val res = multipart(
            "sendPhoto",
            mapOf("chat_id" to chatId.toString(), "caption" to caption),
            "photo", "foto.jpg", "image/jpeg", size, writer
        )
        return res.getJSONObject("result").getLong("message_id")
    }

    fun sendVideo(chatId: Long, caption: String, size: Long, writer: (OutputStream) -> Unit) {
        multipart(
            "sendVideo",
            mapOf("chat_id" to chatId.toString(), "caption" to caption, "supports_streaming" to "true"),
            "video", "video.mp4", "video/mp4", size, writer
        )
    }

    /** Var olan fotoğraf mesajının görüntüsünü değiştirir (spam yapmadan "canlı" görünüm). */
    fun editPhoto(chatId: Long, messageId: Long, caption: String, size: Long, writer: (OutputStream) -> Unit) {
        val media = JSONObject()
            .put("type", "photo")
            .put("media", "attach://photo")
            .put("caption", caption)
        multipart(
            "editMessageMedia",
            mapOf(
                "chat_id" to chatId.toString(),
                "message_id" to messageId.toString(),
                "media" to media.toString()
            ),
            "photo", "foto.jpg", "image/jpeg", size, writer
        )
    }

    /** Uzun bekleme (long polling). [offset] = -1 yalnızca en son güncellemeyi döndürür. */
    fun getUpdates(offset: Long, timeoutSec: Int): List<Update> {
        val res = json(
            "getUpdates",
            JSONObject()
                .put("offset", offset)
                .put("timeout", timeoutSec)
                .put("allowed_updates", JSONArray().put("message")),
            readTimeoutMs = (timeoutSec + 15) * 1000
        )
        val array = res.getJSONArray("result")
        val list = ArrayList<Update>(array.length())
        for (i in 0 until array.length()) {
            val update = array.getJSONObject(i)
            val id = update.getLong("update_id")
            val message = update.optJSONObject("message")
            if (message == null) {
                list += Update(id, 0L, "")
            } else {
                list += Update(
                    id,
                    message.getJSONObject("chat").getLong("id"),
                    message.optString("text", "")
                )
            }
        }
        return list
    }

    private fun open(method: String, readTimeoutMs: Int): HttpURLConnection {
        val conn = URL("https://api.telegram.org/bot$token/$method").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 20_000
        conn.readTimeout = readTimeoutMs
        conn.doOutput = true
        return conn
    }

    private fun json(method: String, body: JSONObject, readTimeoutMs: Int = 30_000): JSONObject {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        val conn = open(method, readTimeoutMs)
        try {
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            return parse(conn)
        } finally {
            conn.disconnect()
        }
    }

    private fun multipart(
        method: String,
        fields: Map<String, String>,
        fileField: String,
        fileName: String,
        mime: String,
        size: Long,
        writer: (OutputStream) -> Unit
    ): JSONObject {
        val boundary = "----fotokapan" + System.currentTimeMillis()
        val head = StringBuilder()
        for ((key, value) in fields) {
            head.append("--$boundary\r\n")
            head.append("Content-Disposition: form-data; name=\"$key\"\r\n\r\n")
            head.append(value).append("\r\n")
        }
        head.append("--$boundary\r\n")
        head.append("Content-Disposition: form-data; name=\"$fileField\"; filename=\"$fileName\"\r\n")
        head.append("Content-Type: $mime\r\n\r\n")
        val headBytes = head.toString().toByteArray(Charsets.UTF_8)
        val tailBytes = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)

        val conn = open(method, 120_000)
        try {
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            conn.setFixedLengthStreamingMode(headBytes.size + size + tailBytes.size)
            conn.outputStream.use { out ->
                out.write(headBytes)
                writer(out)
                out.write(tailBytes)
            }
            return parse(conn)
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(conn: HttpURLConnection): JSONObject {
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        val obj = runCatching { JSONObject(text) }.getOrNull()
        if (obj == null || !obj.optBoolean("ok")) {
            val reason = obj?.optString("description").takeUnless { it.isNullOrBlank() } ?: text.take(100)
            throw IOException("Telegram hatası (HTTP $code): $reason")
        }
        return obj
    }
}
