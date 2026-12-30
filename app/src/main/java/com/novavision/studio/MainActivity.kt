package com.novavision.studio

import android.media.MediaMetadataRetriever
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContent { MaterialTheme(darkColorScheme()) { Surface(Modifier.fillMaxSize()) { Editor() } } }
    }
}

@Composable
fun Editor() {
    val ctx = LocalContext.current
    var clips by remember { mutableStateOf(listOf<Clip>()) }
    var sel by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf<androidx.media3.transformer.Transformer?>(null) }
    var vertical by remember { mutableStateOf(true) }
    val clip = clips.getOrNull(sel)
    fun change(c: Clip) { clips = clips.toMutableList().also { it[sel] = c } }

    val video = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) runCatching {
            val r = MediaMetadataRetriever()
            r.setDataSource(ctx, uri)
            val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
            r.release()
            clips = clips + Clip(uri, 0, d)
            sel = clips.lastIndex
        }.onFailure { status = "Não foi possível abrir o vídeo" }
    }
    val ffx = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) status = runCatching {
            val names = readFfx(ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
            val blur = names.any { it.startsWith("ADBE Gaussian Blur") }
            if (blur) clips.getOrNull(sel)?.let { change(it.copy(blur = 5f)) }
            "Encontrado no FFX: ${names.joinToString()}\n" +
                if (blur && clip != null) "Gaussian Blur aplicado com intensidade padrão (valor original não convertido)."
                else "Nada foi aplicado."
        }.getOrElse { "Erro: ${it.message}" }
    }

    Column(Modifier.safeDrawingPadding().padding(12.dp).verticalScroll(rememberScrollState())) {
        Text("NOVA VISION STUDIO", style = MaterialTheme.typography.titleLarge)
        Row {
            Button({ video.launch(arrayOf("video/*")) }) { Text("Importar vídeo") }
            TextButton({ ffx.launch(arrayOf("*/*")) }) { Text("Importar FFX") }
        }
        if (clip != null) {
            Preview(clip)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                clips.forEachIndexed { i, c ->
                    FilterChip(i == sel, { sel = i }, { Text("${i + 1}: ${(c.end - c.start) / 1000}s") })
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton({
                    val mid = (clip.start + clip.end) / 2
                    clips = clips.toMutableList().also { it[sel] = clip.copy(end = mid); it.add(sel + 1, clip.copy(start = mid)) }
                }, enabled = clip.end - clip.start > 1000) { Text("Dividir ao meio") }
                TextButton({ clips = clips.toMutableList().also { it.add(sel, clip) } }) { Text("Duplicar") }
                TextButton({ clips = clips.filterIndexed { i, _ -> i != sel }; sel = 0 }) { Text("Excluir") }
            }
            Control("Início (s)", clip.start / 1000f, 0f..maxOf(0.1f, (clip.end - 500) / 1000f)) { change(clip.copy(start = (it * 1000).toLong())) }
            var total by remember(clip.uri) { mutableLongStateOf(clip.end) }
            total = maxOf(total, clip.end)
            Control("Fim (s)", clip.end / 1000f, (clip.start + 500) / 1000f..maxOf(total, clip.start + 600) / 1000f) { change(clip.copy(end = (it * 1000).toLong())) }
            Control("Velocidade", clip.speed, 0.25f..4f) { change(clip.copy(speed = it)) }
            Control("Brilho", clip.brightness, -0.5f..0.5f) { change(clip.copy(brightness = it)) }
            Control("Contraste", clip.contrast, -0.5f..0.5f) { change(clip.copy(contrast = it)) }
            Control("Saturação", clip.saturation, -100f..100f) { change(clip.copy(saturation = it)) }
            Control("Desfoque", clip.blur, 0f..15f) { change(clip.copy(blur = it)) }
            Control("Rotação", clip.rotation, -180f..180f) { change(clip.copy(rotation = it)) }
            Row { Text("Vertical 9:16  "); Switch(vertical, { vertical = it }) }
            if (busy == null) Row {
                listOf(720, 1080, 2160).forEach { h ->
                    TextButton({
                        status = "Exportando..."
                        runCatching { busy = export(ctx, clips, h, vertical) { status = it; busy = null } }
                            .onFailure { status = "Erro: ${it.message}" }
                    }) { Text("Exportar ${h}p") }
                }
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                TextButton({ busy?.cancel(); busy = null; status = "Cancelado" }) { Text("Cancelar") }
            }
        }
        Text(status)
    }
}

@Composable
fun Control(label: String, value: Float, range: ClosedFloatingPointRange<Float>, set: (Float) -> Unit) {
    Text("$label: %.2f".format(value))
    Slider(value, set, valueRange = range)
}

@Composable
fun Preview(clip: Clip) {
    val ctx = LocalContext.current
    key(clip) {
        val player = remember {
            ExoPlayer.Builder(ctx).build().apply {
                setVideoEffects(clip.videoEffects())
                setMediaItem(clip.mediaItem())
                setPlaybackSpeed(clip.speed)
                prepare()
            }
        }
        DisposableEffect(Unit) { onDispose { player.release() } }
        AndroidView({ PlayerView(it).apply { this.player = player } }, Modifier.fillMaxWidth().height(240.dp))
    }
}
