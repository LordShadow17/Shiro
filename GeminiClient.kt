package com.rahmat.companion

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object GeminiClient {
    fun chat(
        apiKey: String,
        model: String,
        persona: String,
        history: List<Pair<String, String>>,
        userText: String,
        jpegBase64: String?
    ): String {
        val contents = JSONArray()
        for ((role, text) in history) {
            contents.put(
                JSONObject().put("role", role)
                    .put("parts", JSONArray().put(JSONObject().put("text", text)))
            )
        }
        val parts = JSONArray().put(JSONObject().put("text", userText))
        if (jpegBase64 != null) {
            parts.put(
                JSONObject().put(
                    "inlineData",
                    JSONObject().put("mimeType", "image/jpeg").put("data", jpegBase64)
                )
            )
        }
        contents.put(JSONObject().put("role", "user").put("parts", parts))

        val system = persona + "\n\nYou are shown as a small character on the user's phone. " +
            "When a screenshot is attached, it is the user's current phone screen. " +
            "Keep replies short (1-3 sentences): they appear in a small bubble and are spoken aloud."
        val body = JSONObject()
            .put("contents", contents)
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system)))
            )

        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("x-goog-api-key", apiKey)
        conn.connectTimeout = 20000
        conn.readTimeout = 60000
        conn.doOutput = true
        conn.outputStream.use { it.write(body.toString().toByteArray()) }

        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream.bufferedReader().use { it.readText() }
        if (code !in 200..299) throw RuntimeException("HTTP $code: ${text.take(300)}")

        val out = StringBuilder()
        val ps = JSONObject(text).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        for (i in 0 until ps.length()) out.append(ps.getJSONObject(i).optString("text"))
        return out.toString().trim()
    }
}
