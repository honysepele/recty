package com.recrty

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object Lines {
    private val l = listOf(
        "Gila, momen seru banget!", "Wih, keren parah!", "Nggak nyangka, mantap!",
        "Itu tadi epik!", "Sikat terus!", "Wah, gawat gawat!", "Luar biasa!", "Josss, mantul!"
    )
    fun pick(i: Int) = l[i % l.size]
}

object Http {
    fun post(url: String, headers: Map<String, String>, body: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 15000
        c.readTimeout = 60000
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        val st = if (code in 200..299) c.inputStream else c.errorStream
        val data = st?.readBytes() ?: ByteArray(0)
        if (code !in 200..299) throw Exception("HTTP $code ${String(data).take(100)}")
        return data
    }
}

object AiVoice {
    private var combo: String? = null

    fun provider(key: String, pref: String): String? {
        if (pref != "auto") return pref
        val k = key.trim()
        return when {
            k.startsWith("AIza") -> "gemini"
            k.startsWith("sk-api-") || k.startsWith("sk-cp-") || k.startsWith("eyJ") -> "minimax"
            k.startsWith("sk_") -> "eleven"
            k.startsWith("sk-") -> "openai"
            else -> null
        }
    }

    private fun <T> first(items: List<String>, f: (String) -> T): T {
        var e: Exception? = null
        for (i in items) {
            try { return f(i) } catch (x: Exception) { e = x }
        }
        throw e ?: Exception("kosong")
    }

    fun synth(p: String, key: String, text: String): ShortArray = when (p) {
        "openai" -> first(listOf("gpt-4o-mini-tts", "tts-1")) { m ->
            val j = JSONObject().put("model", m).put("input", text).put("voice", "alloy").put("response_format", "wav")
            if (m.contains("mini-tts")) j.put("instructions", "Bicara Bahasa Indonesia, antusias seperti komentator game.")
            val b = Http.post("https://api.openai.com/v1/audio/speech", mapOf("Authorization" to "Bearer $key"), j.toString())
            Pcm.fromBytes(b)!!
        }
        "gemini" -> first(listOf("gemini-2.5-flash-preview-tts", "gemini-2.5-pro-preview-tts")) { m ->
            val body = """{"contents":[{"parts":[{"text":${JSONObject.quote("Ucapkan dengan antusias dalam Bahasa Indonesia: $text")}}]}],"generationConfig":{"responseModalities":["AUDIO"],"speechConfig":{"voiceConfig":{"prebuiltVoiceConfig":{"voiceName":"Puck"}}}}}"""
            val r = JSONObject(String(Http.post("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent", mapOf("x-goog-api-key" to key), body)))
            val d = r.getJSONArray("candidates").getJSONObject(0).getJSONObject("content")
                .getJSONArray("parts").getJSONObject(0).getJSONObject("inlineData").getString("data")
            Pcm.raw(Base64.decode(d, Base64.DEFAULT), 24000)
        }
        "minimax" -> {
            val combos = ArrayList<String>()
            for (h in listOf("https://api.minimax.io", "https://api.minimaxi.com"))
                for (m in listOf("speech-2.8-turbo", "speech-2.6-turbo", "speech-02-turbo"))
                    for (v in listOf("Indonesian_SweetGirl", "English_expressive_narrator"))
                        combos.add("$h|$m|$v")
            combo?.let { combos.remove(it); combos.add(0, it) }
            first(combos) { c ->
                val (h, m, v) = c.split("|")
                val j = JSONObject().put("model", m).put("text", text).put("stream", false)
                    .put("language_boost", "Indonesian")
                    .put("voice_setting", JSONObject().put("voice_id", v).put("speed", 1.1).put("vol", 1).put("pitch", 0))
                    .put("audio_setting", JSONObject().put("sample_rate", 32000).put("bitrate", 128000).put("format", "mp3").put("channel", 1))
                val r = JSONObject(String(Http.post("$h/v1/t2a_v2", mapOf("Authorization" to "Bearer $key"), j.toString())))
                val st = r.getJSONObject("base_resp")
                if (st.getInt("status_code") != 0) throw Exception(st.optString("status_msg"))
                val hex = r.getJSONObject("data").getString("audio")
                val bytes = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
                val pcm = Pcm.fromBytes(bytes)!!
                combo = c
                pcm
            }
        }
        "eleven" -> first(listOf("eleven_multilingual_v2", "eleven_flash_v2_5")) { m ->
            val j = JSONObject().put("text", text).put("model_id", m)
            val b = Http.post(
                "https://api.elevenlabs.io/v1/text-to-speech/21m00Tcm4TlvDq8ikWAM?output_format=pcm_24000",
                mapOf("xi-api-key" to key), j.toString()
            )
            Pcm.raw(b, 24000)
        }
        else -> throw Exception("provider tidak dikenal")
    }
}

class VoiceEngine(private val ctx: Context, private val p: SharedPreferences) {
    private var tts: TextToSpeech? = null
    private var ai = p.getString("vmode", "default") == "ai"

    fun speak(text: String): ShortArray? {
        if (ai) {
            val key = p.getString("key", "")!!.trim()
            val prov = AiVoice.provider(key, p.getString("prov", "auto")!!)
            if (key.isEmpty() || prov == null) {
                RecState.note = "AI voice: key kosong atau provider tidak dikenali, pakai suara default"
                ai = false
            } else {
                try {
                    return AiVoice.synth(prov, key, text)
                } catch (e: Exception) {
                    RecState.note = "AI voice gagal ($prov): ${e.message?.take(80)}. Pakai suara default"
                    ai = false
                }
            }
        }
        return ttsSpeak(text)
    }

    private fun engine(): TextToSpeech? {
        tts?.let { return it }
        val l = CountDownLatch(1)
        var ok = false
        val t = TextToSpeech(ctx) { ok = it == TextToSpeech.SUCCESS; l.countDown() }
        l.await(8, TimeUnit.SECONDS)
        if (!ok) { t.shutdown(); return null }
        t.language = Locale("id", "ID")
        t.setSpeechRate(1.15f)
        t.setPitch(1.1f)
        tts = t
        return t
    }

    private fun ttsSpeak(text: String): ShortArray? {
        val t = engine() ?: return null
        val f = File(ctx.cacheDir, "tts_${System.nanoTime()}.wav")
        val l = CountDownLatch(1)
        var ok = false
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(u: String?) {}
            override fun onDone(u: String?) { ok = true; l.countDown() }
            @Deprecated("Deprecated in Java")
            override fun onError(u: String?) { l.countDown() }
        })
        if (t.synthesizeToFile(text, Bundle(), f, "u") != TextToSpeech.SUCCESS) return null
        l.await(15, TimeUnit.SECONDS)
        val r = if (ok) Pcm.fromBytes(f.readBytes()) else null
        f.delete()
        return r
    }

    fun close() { tts?.shutdown() }
}
