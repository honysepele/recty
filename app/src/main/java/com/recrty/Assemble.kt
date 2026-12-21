@file:OptIn(UnstableApi::class)

package com.recrty

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.Spannable
import android.text.SpannableString
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.TextOverlay
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object Cards {
    fun size(f: File): Pair<Int, Int> {
        val r = MediaMetadataRetriever()
        r.setDataSource(f.path)
        val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt()
        val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt()
        r.release()
        return w to h
    }

    fun make(dir: File, name: String, w: Int, h: Int, title: String, sub: String): File {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.parseColor("#0F1115"))
        val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF3B5C") }
        c.drawRect(w * 0.1f, h * 0.38f, w * 0.1f + w * 0.14f, h * 0.38f + h * 0.006f, accent)

        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = w * 0.11f
        }
        val up = title.uppercase()
        val tl = StaticLayout.Builder.obtain(up, 0, up.length, tp, (w * 0.8f).toInt())
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
        c.save()
        c.translate(w * 0.1f, h * 0.40f)
        tl.draw(c)
        c.restore()

        val sp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#8A8F9B")
            textSize = w * 0.045f
        }
        val sl = StaticLayout.Builder.obtain(sub, 0, sub.length, sp, (w * 0.8f).toInt())
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
        c.save()
        c.translate(w * 0.1f, h * 0.40f + tl.height + h * 0.02f)
        sl.draw(c)
        c.restore()

        val bp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF3B5C")
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = w * 0.04f
        }
        c.drawText("recrty", w * 0.1f, h * 0.93f, bp)

        val f = File(dir, "$name.png")
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return f
    }
}

object Assemble {
    const val CARD_US = 2_500_000L

    fun build(ctx: Context, intro: File, game: File, outro: File, dst: File, mark: String): Boolean {
        val latch = CountDownLatch(1)
        var ok = false
        Handler(Looper.getMainLooper()).post {
            try {
                val ie = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(intro)))
                    .setDurationUs(CARD_US).setFrameRate(30).setRemoveAudio(true).build()
                val oe = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(outro)))
                    .setDurationUs(CARD_US).setFrameRate(30).setRemoveAudio(true).build()

                val sp = SpannableString(mark)
                sp.setSpan(ForegroundColorSpan(Color.WHITE), 0, sp.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                sp.setSpan(AbsoluteSizeSpan(40), 0, sp.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                val os = OverlaySettings.Builder()
                    .setOverlayFrameAnchor(1f, -1f)
                    .setBackgroundFrameAnchor(0.94f, -0.96f)
                    .build()
                val ov = OverlayEffect(
                    ImmutableList.of<TextureOverlay>(TextOverlay.createStaticTextOverlay(sp, os))
                )
                val ge = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(game)))
                    .setRemoveAudio(true)
                    .setEffects(Effects(emptyList<AudioProcessor>(), listOf<Effect>(ov)))
                    .build()

                val seq = EditedMediaItemSequence(listOf(ie, ge, oe))
                val comp = Composition.Builder(listOf(seq)).build()
                val t = Transformer.Builder(ctx)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            ok = true
                            latch.countDown()
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            latch.countDown()
                        }
                    })
                    .build()
                t.start(comp, dst.path)
            } catch (e: Throwable) {
                latch.countDown()
            }
        }
        latch.await(15, TimeUnit.MINUTES)
        return ok && dst.exists() && dst.length() > 0
    }
}
