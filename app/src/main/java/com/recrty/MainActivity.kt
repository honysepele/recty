package com.recrty

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File

private val Bg = Color(0xFF0F1115)
private val Card = Color(0xFF1A1D24)
private val Accent = Color(0xFFFF3B5C)
private val Mute = Color(0xFF8A8F9B)

class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences("recrty", 0) }
    private var mode by mutableStateOf("seru")
    private var edit by mutableStateOf(true)
    private var title by mutableStateOf("")
    private var voice by mutableStateOf(false)
    private var vmode by mutableStateOf("default")
    private var prov by mutableStateOf("auto")
    private var key by mutableStateOf("")

    private val perm = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        cap.launch(mgr.createScreenCaptureIntent())
    }

    private val cap = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val d = r.data
        if (r.resultCode == RESULT_OK && d != null) {
            ContextCompat.startForegroundService(
                this,
                Intent(this, RecService::class.java)
                    .putExtra("mode", mode)
                    .putExtra("code", r.resultCode)
                    .putExtra("data", d)
            )
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        edit = prefs.getBoolean("edit", true)
        title = prefs.getString("title", "")!!
        voice = prefs.getBoolean("voice", false)
        vmode = prefs.getString("vmode", "default")!!
        prov = prefs.getString("prov", "auto")!!
        key = prefs.getString("key", "")!!
        setContent { Ui() }
    }

    private fun share(f: File) {
        val u = FileProvider.getUriForFile(this, "$packageName.fp", f)
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, u)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(i, "Upload ke"))
    }

    @Composable
    private fun Ui() {
        Column(
            Modifier.fillMaxSize().background(Bg).statusBarsPadding()
                .verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("RECTY", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
            Text("Rekam • pilih highlight • siap upload", color = Mute, fontSize = 13.sp)
            Spacer(Modifier.height(26.dp))
            Text("PILIH MODE REKAMAN", color = Mute, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))

            ModeCard("Bagian Seru", "Deteksi puncak suara mic dan game, lalu ambil cuplikan sekitar momen terbaik.", mode == "seru") {
                if (!RecState.recording) mode = "seru"
            }
            Spacer(Modifier.height(12.dp))
            ModeCard("Clip Otomatis", "Rekam hingga 60 detik. Recty memilih bagian paling ramai, bukan menyimpan semua durasi.", mode == "clip") {
                if (!RecState.recording) mode = "clip"
            }
            Spacer(Modifier.height(18.dp))
            Text("PENGATURAN HASIL", color = Mute, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))

            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Card).padding(20.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Auto edit", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text("Opening, gameplay, penutup, dan watermark", color = Mute, fontSize = 13.sp)
                    }
                    Switch(checked = edit, enabled = !RecState.recording, onCheckedChange = {
                        edit = it
                        prefs.edit().putBoolean("edit", it).apply()
                    })
                }
                if (edit) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it; prefs.edit().putString("title", it).apply() },
                        label = { Text("Judul opening (kosong = otomatis)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Card).padding(20.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Voice", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text("Komentar suara otomatis di tiap momen seru", color = Mute, fontSize = 13.sp)
                    }
                    Switch(checked = voice, enabled = !RecState.recording, onCheckedChange = {
                        voice = it
                        prefs.edit().putBoolean("voice", it).apply()
                    })
                }
                if (voice) {
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("Default", vmode == "default") { vmode = "default"; prefs.edit().putString("vmode", "default").apply() }
                        Pill("AI", vmode == "ai") { vmode = "ai"; prefs.edit().putString("vmode", "ai").apply() }
                    }
                    if (vmode == "ai") {
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("auto" to "Auto", "minimax" to "MiniMax", "openai" to "OpenAI", "gemini" to "Gemini", "eleven" to "ElevenLabs").forEach { (k, l) ->
                                Pill(l, prov == k) { prov = k; prefs.edit().putString("prov", k).apply() }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = key,
                            onValueChange = { key = it; prefs.edit().putString("key", it).apply() },
                            label = { Text("API key") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(6.dp))
                        val d = AiVoice.provider(key, prov)
                        Text(
                            if (key.isBlank()) "Tempel API key. Provider dan model dipilih otomatis."
                            else if (d == null) "Provider tidak dikenali, pilih manual."
                            else "Provider: $d. Model otomatis.",
                            color = Mute, fontSize = 12.sp
                        )
                    }
                }
            }

            Spacer(Modifier.height(32.dp))

            if (RecState.recording) {
                Text(
                    "%02d:%02d".format(RecState.seconds / 60, RecState.seconds % 60),
                    color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold
                )
                Text("Highlight terdeteksi: ${RecState.seru}", color = Accent, fontSize = 14.sp)
                Spacer(Modifier.height(16.dp))
            }
            if (RecState.processing) {
                Text("Mengedit otomatis...", color = Accent, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(16.dp))
            }
            if (RecState.note.isNotEmpty()) {
                Text(RecState.note, color = Mute, fontSize = 12.sp)
                Spacer(Modifier.height(12.dp))
            }

            val res = RecState.result
            if (res != null && !RecState.recording && !RecState.processing) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Btn("Upload", Accent, Modifier.weight(1f)) { share(res) }
                    Btn("Tersimpan di Movies/recrty", Card, Modifier.weight(1f)) {}
                }
                Spacer(Modifier.height(20.dp))
            }

            Box(
                Modifier.size(84.dp).clip(CircleShape).background(Accent)
                    .clickable(enabled = !RecState.processing) {
                        if (RecState.recording) {
                            startService(Intent(this@MainActivity, RecService::class.java).setAction("stop"))
                        } else {
                            perm.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.size(if (RecState.recording) 28.dp else 34.dp)
                        .clip(if (RecState.recording) RoundedCornerShape(6.dp) else CircleShape)
                        .background(Color.White)
                )
            }
            Text(if (RecState.recording) "KETUK UNTUK BERHENTI" else "KETUK UNTUK MULAI", color = Mute, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(24.dp))
        }
    }

    @Composable
    private fun ModeCard(title: String, sub: String, on: Boolean, click: () -> Unit) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(if (on) Accent.copy(alpha = 0.16f) else Card)
                .clickable { click() }.padding(20.dp)
        ) {
            Text(title, color = if (on) Accent else Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(sub, color = Mute, fontSize = 13.sp)
        }
    }

    @Composable
    private fun Pill(t: String, on: Boolean, click: () -> Unit) {
        Box(
            Modifier.clip(RoundedCornerShape(50)).background(if (on) Accent else Bg)
                .clickable { click() }.padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Text(t, color = if (on) Color.White else Mute, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }

    @Composable
    private fun Btn(t: String, c: Color, m: Modifier, click: () -> Unit) {
        Box(
            m.height(52.dp).clip(RoundedCornerShape(16.dp)).background(c).clickable { click() },
            contentAlignment = Alignment.Center
        ) {
            Text(t, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
