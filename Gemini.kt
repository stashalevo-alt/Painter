package com.example.geminipainter

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object Gemini {
    // Если модель устарела, поменяй название здесь.
    const val MODEL = "gemini-2.5-flash"

    private const val SYSTEM = """You control a finger that draws in a painting app (ibis Paint) on an Android phone.
You get a screenshot. Coordinates are integers 0..1000: (0,0) top-left, (1000,1000) bottom-right of the screenshot.
The user has already selected the brush and color. Draw ONLY on the canvas area, never on toolbars or buttons.
Reply with JSON only, no markdown:
{"done":false,"note":"short summary of what you drew this step","strokes":[{"points":[[x,y],[x,y]],"ms":600}]}
Rules: at most 12 strokes per reply, at most 40 points per stroke, use many points for smooth curves.
Each stroke is one continuous finger movement. If the picture already matches the request, return done=true and strokes=[]."""

    fun ask(key: String, prompt: String, jpegB64: String, notes: String, step: Int): JSONObject {
        val parts = JSONArray()
            .put(JSONObject().put("text", "Request: $prompt\nStep: $step\nPrevious notes: $notes"))
            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", jpegB64)))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", JSONObject().put("responseMimeType", "application/json"))

        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent")
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("x-goog-api-key", key)
        conn.doOutput = true
        conn.connectTimeout = 20000
        conn.readTimeout = 90000
        conn.outputStream.use { it.write(body.toString().toByteArray()) }

        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream.bufferedReader().readText()
        if (code !in 200..299) throw IOException("HTTP $code: ${text.take(200)}")

        var out = JSONObject(text).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
        out = out.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        return JSONObject(out)
    }
}
