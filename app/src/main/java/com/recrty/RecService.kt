package com.recrty

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

object RecState {
    var recording by mutableStateOf(false)
    var processing by mutableStateOf(false)
    var seconds by mutableIntStateOf(0)
    var seru by mutableIntStateOf(0)
    var result by mutableStateOf<File?>(null)
    var note by mutableStateOf("")
}

class RecService : Service() {
    private var rec: MediaRecorder? = null
    private var proj: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var raw: File? = null
    private var mode = "seru"
    private var t0 = 0L
    private var avg = 3000.0
    private var last = -100000L
    private var bestPeak = 0
    private var bestPeakAt = 0L
    private val marks = ArrayList<Long>()
    private val h = Handler(Looper.getMainLooper())

    private var gameRec: AudioRecord? = null
    private var gameThread: Thread? = null
    private var gameFile: File? = null
    private var gameDelay = 0L
    @Volatile private var gameRun = false
    @Volatile private var gamePeak = 0

    private val tick = object : Runnable {
        override fun run() {
            val r = rec ?: return
            val t = SystemClock.elapsedRealtime() - t0
            RecState.seconds = (t / 1000).toInt()
            val mic = try { r.maxAmplitude } catch (e: Exception) { 0 }
            val g = gamePeak
            gamePeak = 0
            val a = maxOf(mic, g)
            // Simpan kandidat momen untuk KEDUA mode. Cooldown mencegah
            // satu suara panjang menghasilkan terlalu banyak potongan.
            if (a > bestPeak) {
                bestPeak = a
                bestPeakAt = t
            }
            val threshold = maxOf(6500.0, avg * 1.85)
            if (a > threshold && t - last >= 9000L) {
                marks.add(t)
                last = t
                RecState.seru = marks.size
            }
            // Baseline bergerak lambat agar suara latar tidak langsung
            // menaikkan ambang deteksi.
            avg = avg * 0.992 + a * 0.008
            if (mode == "clip" && t >= 60000) { finish(); return }
            h.postDelayed(this, 150)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == "stop") {
            if (rec == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() } else finish()
            return START_NOT_STICKY
        }
        if (rec != null || i == null) return START_NOT_STICKY
        mode = i.getStringExtra("mode") ?: "seru"
        val code = i.getIntExtra("code", 0)
        @Suppress("DEPRECATION")
        val data = i.getParcelableExtra<Intent>("data") ?: return START_NOT_STICKY
        startFg()
        marks.clear()
        avg = 3000.0
        last = -100000L
        bestPeak = 0
        bestPeakAt = 0L
        RecState.seru = 0
        RecState.note = ""
        try {
            begin(code, data)
        } catch (e: Exception) {
            RecState.recording = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startFg() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("rec", "recrty", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 0, Intent(this, RecService::class.java).setAction("stop"),
            PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, "rec")
            .setContentTitle("recrty merekam")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_pause, "Stop", stop).build())
            .build()
        startForeground(
            1, n,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        )
    }

    private fun startGame(p: MediaProjection, dir: File) {
        try {
            val cfg = AudioPlaybackCaptureConfiguration.Builder(p)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .build()
            val fmt = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(Pcm.SR)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()
            val ar = AudioRecord.Builder()
                .setAudioFormat(fmt)
                .setAudioPlaybackCaptureConfig(cfg)
                .setBufferSizeInBytes(16384)
                .build()
            val f = File(dir, "game_${System.currentTimeMillis()}.pcm")
            ar.startRecording()
            gameDelay = SystemClock.elapsedRealtime() - t0
            gameRec = ar
            gameFile = f
            gameRun = true
            gameThread = Thread {
                val buf = ShortArray(2048)
                val bb = ByteBuffer.allocate(buf.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                FileOutputStream(f).buffered().use { o ->
                    while (gameRun) {
                        val n = ar.read(buf, 0, buf.size)
                        if (n < 0) break
                        if (n == 0) continue
                        var pk = 0
                        bb.clear()
                        for (i in 0 until n) {
                            val a = abs(buf[i].toInt())
                            if (a > pk) pk = a
                            bb.putShort(buf[i])
                        }
                        o.write(bb.array(), 0, n * 2)
                        if (pk > gamePeak) gamePeak = pk
                    }
                }
            }.also { it.start() }
        } catch (e: Exception) {
            gameRec = null
            gameFile = null
        }
    }

    private fun stopGame() {
        gameRun = false
        try { gameThread?.join(1500) } catch (_: Exception) {}
        try { gameRec?.stop() } catch (_: Exception) {}
        try { gameRec?.release() } catch (_: Exception) {}
        gameRec = null
    }

    private fun begin(code: Int, data: Intent) {
        val dm = resources.displayMetrics
        var w = dm.widthPixels
        var hh = dm.heightPixels
        if (w > 1080) { hh = hh * 1080 / w; w = 1080 }
        w = w / 2 * 2
        hh = hh / 2 * 2
        val dir = getExternalFilesDir(Environment.DIRECTORY_MOVIES)!!
        dir.mkdirs()
        raw = File(dir, "raw_${System.currentTimeMillis()}.mp4")

        @Suppress("DEPRECATION")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
        r.setAudioSource(MediaRecorder.AudioSource.MIC)
        r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        r.setVideoSize(w, hh)
        r.setVideoFrameRate(30)
        r.setVideoEncodingBitRate(8_000_000)
        r.setAudioChannels(1)
        r.setAudioEncodingBitRate(128_000)
        r.setAudioSamplingRate(Pcm.SR)
        r.setOutputFile(raw!!.path)
        r.prepare()

        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val p = mgr.getMediaProjection(code, data)
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { h.post { finish() } }
        }, h)
        vd = p.createVirtualDisplay(
            "recrty", w, hh, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null
        )
        proj = p
        rec = r
        r.start()
        t0 = SystemClock.elapsedRealtime()
        startGame(p, dir)
        RecState.recording = true
        RecState.result = null
        RecState.seconds = 0
        h.post(tick)
    }

    private fun finish() {
        val r = rec ?: return
        rec = null
        h.removeCallbacks(tick)
        try { r.stop() } catch (_: Exception) {}
        r.release()
        stopGame()
        vd?.release()
        proj?.stop()
        RecState.recording = false
        RecState.processing = true
        val src = raw!!
        // Jika tidak ada lonjakan yang lolos ambang, tetap ambil
        // momen dengan puncak audio tertinggi, bukan seluruh rekaman.
        if (marks.isEmpty() && bestPeakAt > 0L) marks.add(bestPeakAt)
        val ses = Session(src, ArrayList(marks), gameFile, gameDelay, mode)
        Thread {
            var out: File
            try {
                out = Pipeline.run(this, ses)
            } catch (e: Throwable) {
                RecState.note = "Edit gagal, hasil penuh disimpan: ${e.message?.take(60)}"
                out = File(src.parent, "recrty_${System.currentTimeMillis()}.mp4")
                src.copyTo(out, true)
            }
            src.delete()
            gameFile?.delete()
            try { Editor.export(this, out) } catch (_: Exception) {}
            RecState.result = out
            RecState.processing = false
            h.post { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
        }.start()
    }
}
