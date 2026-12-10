package com.screenanswer.island

import android.graphics.Bitmap
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

data class SolveResult(
    val success: Boolean,
    val answer: String,
    val coreConcept: String
)

class AiSolver(
    private val apiKey: String,
    private val model: String,
    private val baseUrl: String
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    fun solveBitmap(bitmap: Bitmap): SolveResult {
        if (apiKey.isBlank()) {
            return SolveResult(false, "API Key Kosong", "Isi API Key gk-... di aplikasi utama")
        }

        val imgB64 = compressToBase64(bitmap)
        val prompt = """
            Fokus HANYA pada kotak soal gelap di tengah-atas dan 4 kotak pilihan (1, 2, 3, 4 dari kiri ke kanan) di bawah. Abaikan background.
            Balas HANYA 2 baris:
            **JAWABAN:** [Nomor 1/2/3/4 + teks]
            **INTI_SOAL:** [maks 8 kata]
        """.trimIndent()

        val contentArray = JSONArray().apply {
            put(JSONObject().apply {
                put("type", "text")
                put("text", prompt)
            })
            put(JSONObject().apply {
                put("type", "image_url")
                put("image_url", JSONObject().apply {
                    put("url", "data:image/jpeg;base64,$imgB64")
                })
            })
        }

        val payload = JSONObject().apply {
            put("model", model.ifBlank { "claude-sonnet-5-5" })
            put("max_tokens", 50)
            put("temperature", 0.0)
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", contentArray)
                })
            })
        }

        val req = Request.Builder()
            .url(baseUrl.ifBlank { "https://ai.geraikita.com/v1/chat/completions" })
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return try {
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return SolveResult(false, "HTTP ${resp.code}", body.take(80))
                }
                val json = JSONObject(body)
                val choices = json.optJSONArray("choices")
                if (choices != null && choices.length() > 0) {
                    val text = choices.getJSONObject(0)
                        .getJSONObject("message")
                        .optString("content", "")
                        .trim()
                    parseResponse(text)
                } else {
                    SolveResult(false, "Respon Kosong", "Coba scan ulang")
                }
            }
        } catch (e: Exception) {
            SolveResult(false, "Koneksi Error", e.message ?: "Gagal menghubungi AI")
        }
    }

    private fun compressToBase64(src: Bitmap, maxDim: Int = 768): String {
        val w = src.width
        val h = src.height
        val scaled = if (maxOf(w, h) > maxDim) {
            val ratio = maxDim.toFloat() / maxOf(w, h)
            Bitmap.createScaledBitmap(src, (w * ratio).toInt(), (h * ratio).toInt(), true)
        } else {
            src
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 70, out)
        if (scaled !== src) scaled.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun parseResponse(text: String): SolveResult {
        var answer = ""
        var concept = ""
        for (raw in text.lines()) {
            val line = raw.trim()
            val lower = line.lowercase()
            when {
                lower.startsWith("**jawaban:**") || lower.startsWith("jawaban:") -> {
                    answer = line.substringAfter(":").trim().trim('*', ' ')
                }
                lower.startsWith("**inti_soal:**") || lower.startsWith("inti_soal:") || lower.startsWith("**inti soal:**") -> {
                    concept = line.substringAfter(":").trim().trim('*', ' ')
                }
            }
        }
        if (answer.isBlank()) answer = text.lines().firstOrNull()?.take(60) ?: "Tidak terbaca"
        if (concept.isBlank()) concept = "Terjawab"
        return SolveResult(true, answer, concept)
    }
}
