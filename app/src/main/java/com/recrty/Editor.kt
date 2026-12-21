package com.recrty

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import java.io.File
import java.nio.ByteBuffer

data class Part(val outUs: Long, val baseUs: Long, val lenUs: Long)

object Editor {

    fun plan(marks: List<Long>): List<LongArray> {
        val out = ArrayList<LongArray>()
        for (t in marks) {
            val s = maxOf(0L, t - 3000)
            val e = t + 4000
            if (out.isNotEmpty() && s <= out.last()[1] + 1500) out.last()[1] = e
            else out.add(longArrayOf(s, e))
        }
        return out
    }

    fun cut(src: File, segs: List<LongArray>, dst: File): List<Part> {
        val parts = ArrayList<Part>()
        val ex = MediaExtractor()
        ex.setDataSource(src.path)
        val mux = MediaMuxer(dst.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val map = HashMap<Int, Int>()
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                ex.selectTrack(i)
                map[i] = mux.addTrack(f)
            }
        }
        mux.start()
        val buf = ByteBuffer.allocate(2 * 1024 * 1024)
        val info = MediaCodec.BufferInfo()
        var offset = 0L
        for (s in segs) {
            ex.seekTo(s[0] * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val base = ex.sampleTime
            if (base < 0) continue
            var last = 0L
            while (true) {
                val size = ex.readSampleData(buf, 0)
                if (size < 0) break
                val t = ex.sampleTime
                if (t > s[1] * 1000) break
                if (t >= base) {
                    val flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                        MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    info.set(0, size, offset + (t - base), flags)
                    mux.writeSampleData(map[ex.sampleTrackIndex]!!, buf, info)
                    if (t - base > last) last = t - base
                }
                ex.advance()
            }
            parts.add(Part(offset, base, last + 33000))
            offset += last + 33000
        }
        mux.stop()
        mux.release()
        ex.release()
        return parts
    }

    fun export(ctx: Context, f: File): Uri? {
        val v = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, f.name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/recrty")
        }
        val u = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v) ?: return null
        ctx.contentResolver.openOutputStream(u)?.use { o -> f.inputStream().use { it.copyTo(o) } }
        return u
    }
}
