package com.recrty

import android.content.Context
import android.media.MediaCodec
import android.media.MediaMetadataRetriever
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class Session(val raw: File, val marks: List<Long>, val game: File?, val gameDelayMs: Long, val mode: String)

object Pipeline {

    private fun addTo(dst: IntArray, d: Int, src: ShortArray, g: Float) {
        for (i in src.indices) {
            val k = d + i
            if (k < 0) continue
            if (k >= dst.size) break
            dst[k] += (src[i] * g).toInt()
        }
    }

    fun run(ctx: Context, s: Session): File {
        Pcm.tmp = ctx.cacheDir
        val dir = s.raw.parentFile!!
        val ts = System.currentTimeMillis()
        val out = File(dir, "recrty_$ts.mp4")
        val durationMs = try {
            MediaMetadataRetriever().run {
                setDataSource(s.raw.path)
                val value = extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                release()
                value
            }
        } catch (_: Exception) { 0L }
        // Clip dan Bagian Seru memakai pemilih highlight yang sama.
        // Batas durasi tetap mengikuti durasi sumber, bukan rentang 24 jam.
        val segs = Editor.plan(s.marks).mapNotNull { range ->
            val start = range[0].coerceAtLeast(0L)
            val end = if (durationMs > 0L) range[1].coerceAtMost(durationMs) else range[1]
            if (end > start) longArrayOf(start, end) else null
        }.ifEmpty {
            val fallbackEnd = if (durationMs > 0L) minOf(durationMs, 12_000L) else 12_000L
            RecState.note = "Audio tidak cukup jelas; dipilih cuplikan awal, bukan seluruh rekaman"
            listOf(longArrayOf(0L, fallbackEnd))
        }
        val cut = File(dir, "cut_$ts.mp4")
        val parts = Editor.cut(s.raw, segs, cut)
        if (parts.isEmpty()) {
            cut.delete()
            throw IllegalStateException("Cuplikan highlight tidak berhasil dipotong")
        }

        val prefs = ctx.getSharedPreferences("recrty", 0)
        val voiceOn = prefs.getBoolean("voice", false)
        val edit = prefs.getBoolean("edit", true)
        val sr = Pcm.SR.toLong()

        var video = cut
        var shiftUs = 0L
        var tailUs = 0L
        val tmp = ArrayList<File>()
        tmp.add(cut)
        if (edit) {
            try {
                val (w, h) = Cards.size(cut)
                val title = prefs.getString("title", "")!!.ifBlank { if (s.mode == "clip") "Clip seru" else "Momen seru" }
                val date = SimpleDateFormat("d MMMM yyyy", Locale("id", "ID")).format(Date())
                val a = Cards.make(ctx.cacheDir, "intro", w, h, title, date)
                val b = Cards.make(ctx.cacheDir, "outro", w, h, "Makasih udah nonton", "Sampai ketemu di momen seru berikutnya")
                val comp = File(dir, "comp_$ts.mp4")
                tmp.add(comp)
                if (Assemble.build(ctx, a, cut, b, comp, "recrty")) {
                    video = comp
                    shiftUs = Assemble.CARD_US
                    tailUs = Assemble.CARD_US
                } else {
                    RecState.note = "Opening dan penutup gagal dibuat, hasil tanpa opening"
                }
                a.delete()
                b.delete()
            } catch (e: Throwable) {
                RecState.note = "Opening dan penutup gagal dibuat, hasil tanpa opening"
            }
        }

        val mic = Pcm.decode(s.raw) ?: ShortArray(0)
        val game = s.game?.takeIf { it.length() > 0 }
        val gameTotal = ((parts.last().outUs + parts.last().lenUs) * sr / 1_000_000).toInt()
        val shift = (shiftUs * sr / 1_000_000).toInt()
        val total = shift + gameTotal + (tailUs * sr / 1_000_000).toInt()
        val acc = IntArray(total)
        val voice = IntArray(total)
        val duck = FloatArray(total) { 1f }
        val raf = game?.let { RandomAccessFile(it, "r") }
        for (p in parts) {
            val d = shift + (p.outUs * sr / 1_000_000).toInt()
            val n = minOf((p.lenUs * sr / 1_000_000).toInt(), total - d)
            val from = p.baseUs * sr / 1_000_000
            addTo(acc, d, Pcm.slice(mic, from, n), 1f)
            if (raf != null) addTo(acc, d, Pcm.sliceFile(raf, from - s.gameDelayMs * sr / 1000, n), 0.8f)
        }
        raf?.close()

        if (voiceOn) {
            val eng = VoiceEngine(ctx, prefs)
            try {
                fun say(text: String, atSample: Int) {
                    val v = eng.speak(text) ?: return
                    if (atSample >= total) return
                    addTo(voice, atSample, v, 1.3f)
                    for (k in atSample until minOf(total, atSample + v.size)) duck[k] = 0.35f
                }
                if (shift > 0) say("Halo semua, ini dia momen serunya!", (sr * 0.4).toInt())
                parts.take(12).forEachIndexed { i, p ->
                    say(Lines.pick(i), shift + ((p.outUs + 200_000) * sr / 1_000_000).toInt())
                }
                if (tailUs > 0) say("Makasih udah nonton, sampai jumpa!", shift + gameTotal + (sr * 0.3).toInt())
            } finally {
                eng.close()
            }
        }

        val mixed = ShortArray(total) { (acc[it] * duck[it] + voice[it]).toInt().coerceIn(-32768, 32767).toShort() }
        Mixer.encodeMux(video, mixed, out)
        tmp.forEach { it.delete() }
        game?.delete()
        return out
    }
}

object Mixer {
    fun encodeMux(videoSrc: File, pcm: ShortArray, dst: File) {
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, Pcm.SR, 1)
        f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        f.setInteger(MediaFormat.KEY_BIT_RATE, 128000)
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        enc.start()

        val chunks = ArrayList<Pair<ByteArray, MediaCodec.BufferInfo>>()
        var outFmt: MediaFormat? = null
        val info = MediaCodec.BufferInfo()
        var pos = 0
        var inDone = false
        var done = false
        while (!done) {
            if (!inDone) {
                val ii = enc.dequeueInputBuffer(10000)
                if (ii >= 0) {
                    val b = enc.getInputBuffer(ii)!!
                    b.clear()
                    b.order(ByteOrder.LITTLE_ENDIAN)
                    val n = minOf(pcm.size - pos, b.capacity() / 2)
                    val pts = pos * 1_000_000L / Pcm.SR
                    if (n <= 0) {
                        enc.queueInputBuffer(ii, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inDone = true
                    } else {
                        for (i in 0 until n) b.putShort(pcm[pos + i])
                        enc.queueInputBuffer(ii, 0, n * 2, pts, 0)
                        pos += n
                    }
                }
            }
            val oi = enc.dequeueOutputBuffer(info, 10000)
            if (oi >= 0) {
                val ob = enc.getOutputBuffer(oi)!!
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val arr = ByteArray(info.size)
                    ob.position(info.offset)
                    ob.limit(info.offset + info.size)
                    ob.get(arr)
                    val bi = MediaCodec.BufferInfo()
                    bi.set(0, info.size, info.presentationTimeUs, info.flags)
                    chunks.add(arr to bi)
                }
                enc.releaseOutputBuffer(oi, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
            } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                outFmt = enc.outputFormat
            }
        }
        enc.stop()
        enc.release()

        val ex = MediaExtractor()
        ex.setDataSource(videoSrc.path)
        var vi = -1
        for (i in 0 until ex.trackCount) {
            if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)!!.startsWith("video/")) { vi = i; break }
        }
        ex.selectTrack(vi)
        val mux = MediaMuxer(dst.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val vt = mux.addTrack(ex.getTrackFormat(vi))
        val at = mux.addTrack(outFmt!!)
        mux.start()
        val buf = ByteBuffer.allocate(2 * 1024 * 1024)
        val bi = MediaCodec.BufferInfo()
        while (true) {
            val sz = ex.readSampleData(buf, 0)
            if (sz < 0) break
            val fl = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            bi.set(0, sz, ex.sampleTime, fl)
            mux.writeSampleData(vt, buf, bi)
            ex.advance()
        }
        for ((arr, i) in chunks) mux.writeSampleData(at, ByteBuffer.wrap(arr), i)
        mux.stop()
        mux.release()
        ex.release()
    }
}
