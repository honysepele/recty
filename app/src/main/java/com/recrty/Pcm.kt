package com.recrty

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

object Pcm {
    const val SR = 44100
    var tmp: File = File("/data/local/tmp")

    fun resample(a: ShortArray, from: Int): ShortArray {
        if (from == SR || a.isEmpty()) return a
        val n = (a.size.toLong() * SR / from).toInt()
        val o = ShortArray(n)
        for (i in 0 until n) {
            val p = i.toDouble() * from / SR
            val k = p.toInt()
            val fr = p - k
            val a0 = a[minOf(k, a.size - 1)].toInt()
            val a1 = a[minOf(k + 1, a.size - 1)].toInt()
            o[i] = (a0 + (a1 - a0) * fr).toInt().toShort()
        }
        return o
    }

    private fun mono(a: ShortArray, ch: Int): ShortArray {
        if (ch <= 1) return a
        val n = a.size / ch
        return ShortArray(n) { i ->
            var s = 0
            for (c in 0 until ch) s += a[i * ch + c]
            (s / ch).toShort()
        }
    }

    fun raw(b: ByteArray, sr: Int): ShortArray {
        val sb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val a = ShortArray(sb.remaining())
        sb.get(a)
        return resample(a, sr)
    }

    private fun wav(b: ByteArray): ShortArray? {
        if (b.size < 44) return null
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val ch = bb.getShort(22).toInt()
        val sr = bb.getInt(24)
        var p = 12
        while (p + 8 <= b.size) {
            val id = String(b, p, 4)
            val sz = bb.getInt(p + 4)
            if (id == "data") {
                val rest = b.size - p - 8
                val len = if (sz < 0 || sz > rest) rest else sz
                val n = len / 2
                val a = ShortArray(n)
                for (i in 0 until n) a[i] = bb.getShort(p + 8 + i * 2)
                return resample(mono(a, ch), sr)
            }
            p += 8 + sz
        }
        return null
    }

    fun fromBytes(b: ByteArray): ShortArray? {
        if (b.size > 12 && String(b, 0, 4) == "RIFF") return wav(b)
        val f = File.createTempFile("v", ".bin", tmp)
        return try {
            f.writeBytes(b)
            decode(f)
        } finally {
            f.delete()
        }
    }

    fun decode(f: File): ShortArray? {
        val ex = MediaExtractor()
        ex.setDataSource(f.path)
        var ti = -1
        for (i in 0 until ex.trackCount) {
            if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")) { ti = i; break }
        }
        if (ti < 0) { ex.release(); return null }
        ex.selectTrack(ti)
        val fmt = ex.getTrackFormat(ti)
        val dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        dec.configure(fmt, null, null, 0)
        dec.start()
        var sr = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val out = ByteArrayOutputStream()
        val info = MediaCodec.BufferInfo()
        var inDone = false
        var outDone = false
        while (!outDone) {
            if (!inDone) {
                val ii = dec.dequeueInputBuffer(10000)
                if (ii >= 0) {
                    val b = dec.getInputBuffer(ii)!!
                    val n = ex.readSampleData(b, 0)
                    if (n < 0) {
                        dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inDone = true
                    } else {
                        dec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                        ex.advance()
                    }
                }
            }
            val oi = dec.dequeueOutputBuffer(info, 10000)
            if (oi >= 0) {
                val b = dec.getOutputBuffer(oi)!!
                val arr = ByteArray(info.size)
                b.position(info.offset)
                b.limit(info.offset + info.size)
                b.get(arr)
                out.write(arr)
                dec.releaseOutputBuffer(oi, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
            } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val of = dec.outputFormat
                sr = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            }
        }
        dec.stop()
        dec.release()
        ex.release()
        val sb = ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val a = ShortArray(sb.remaining())
        sb.get(a)
        return resample(mono(a, ch), sr)
    }

    fun slice(a: ShortArray, from: Long, n: Int): ShortArray {
        val o = ShortArray(maxOf(n, 0))
        for (i in o.indices) {
            val k = from + i
            if (k >= 0 && k < a.size) o[i] = a[k.toInt()]
        }
        return o
    }

    fun sliceFile(raf: RandomAccessFile, from: Long, n: Int): ShortArray {
        val o = ShortArray(maxOf(n, 0))
        var f = from
        var lead = 0
        if (f < 0) { lead = (-f).toInt().coerceAtMost(o.size); f = 0 }
        val avail = ((raf.length() / 2) - f).coerceAtLeast(0).toInt()
        val cnt = minOf(o.size - lead, avail)
        if (cnt > 0) {
            val bytes = ByteArray(cnt * 2)
            raf.seek(f * 2)
            raf.readFully(bytes)
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(o, lead, cnt)
        }
        return o
    }
}
