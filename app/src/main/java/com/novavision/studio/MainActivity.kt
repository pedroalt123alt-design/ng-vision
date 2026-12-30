package com.novavision.studio

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContent { MaterialTheme(darkColorScheme()) { Surface(Modifier.fillMaxSize()) { Editor() } } }
    }
}

fun Clip.length(): Long = ((end - start) / speed).toLong()

@Composable
fun Editor() {
    val ctx = LocalContext.current
    var clips by remember { mutableStateOf(listOf<Clip>()) }
    var time by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var adjust by remember { mutableStateOf(false) }
    var vertical by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf<androidx.media3.transformer.Transformer?>(null) }

    val total = clips.sumOf { it.length() }
    var index = 0
    var offset = 0L
    while (index < clips.lastIndex && time >= offset + clips[index].length()) {
        offset += clips[index].length()
        index++
    }
    val clip = clips.getOrNull(index)

    val pxPerMs = LocalDensity.current.density * 60f / 1000f
    val scroll = rememberScrollState()
    val dragged by scroll.interactionSource.collectIsDraggedAsState()
    if (dragged) playing = false
    LaunchedEffect(Unit) {
        snapshotFlow { scroll.value }.collect { if (!playing) time = (it / pxPerMs).toLong() }
    }
    LaunchedEffect(time, playing) { if (playing) scroll.scrollTo((time * pxPerMs).toInt()) }

    fun replace(vararg new: Clip) {
        playing = false
        clips = clips.toMutableList().also { it.removeAt(index); it.addAll(index, new.toList()) }
    }
    fun move(to: Int) {
        playing = false
        clips = clips.toMutableList().also { val c = it.removeAt(index); it.add(to, c) }
    }

    val video = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) runCatching {
            val r = MediaMetadataRetriever()
            r.setDataSource(ctx, uri)
            val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
            r.release()
            clips = clips + Clip(uri, 0, d)
        }.onFailure { status = "Não foi possível abrir o vídeo" }
    }
    val ffx = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) status = runCatching {
            val names = readFfx(ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
            val blur = names.any { it.startsWith("ADBE Gaussian Blur") }
            val c = clip
            if (blur && c != null) replace(c.copy(blur = 5f))
            "FFX: ${names.joinToString()}" +
                if (blur && c != null) " (Gaussian Blur aplicado com valor padrão)" else " (nada aplicado)"
        }.getOrElse { "Erro: ${it.message}" }
    }

    Column(Modifier.safeDrawingPadding().fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ video.launch(arrayOf("video/*")) }) { Text("+ Vídeo") }
            TextButton({ ffx.launch(arrayOf("*/*")) }) { Text("FFX") }
            if (clip != null && busy == null) listOf(720, 1080, 2160).forEach { h ->
                TextButton({
                    playing = false
                    status = "Exportando..."
                    runCatching { busy = export(ctx, clips, h, vertical) { status = it; busy = null } }
                        .onFailure { status = "Erro: ${it.message}" }
                }) { Text("⬆ ${h}p") }
            }
            if (busy != null) TextButton({ busy?.cancel(); busy = null; status = "Cancelado" }) { Text("Cancelar") }
        }
        if (busy != null) LinearProgressIndicator(Modifier.fillMaxWidth())

        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
            if (clip == null) Text("Toque em + Vídeo", color = Color.Gray)
            else key(index, clip) {
                Preview(clip, ((time - offset) * clip.speed).toLong(), playing,
                    onTick = { time = offset + (it / clip.speed).toLong().coerceIn(0, maxOf(0, clip.length() - 1)) },
                    onEnd = {
                        time = offset + clip.length()
                        if (index == clips.lastIndex) playing = false
                    })
            }
        }

        Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
            TextButton({
                if (time >= total - 50) { time = 0; playing = false }
                playing = !playing
            }, enabled = clip != null) { Text(if (playing) "⏸" else "▶") }
            Text("%.2f / %.2f s".format(time / 1000f, total / 1000f))
        }
        if (status.isNotEmpty()) Text(status, Modifier.padding(horizontal = 12.dp), maxLines = 3)

        BoxWithConstraints(Modifier.fillMaxWidth().height(80.dp).background(Color(0xFF17171C))) {
            val half = maxWidth / 2
            Row(Modifier.fillMaxSize().horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(half))
                clips.forEachIndexed { i, c -> Block(c, i == index) }
                Spacer(Modifier.width(half))
            }
            Box(Modifier.align(Alignment.Center).width(2.dp).fillMaxHeight().background(Color.Red))
        }

        if (clip != null) {
            val cut = clip.start + ((time - offset) * clip.speed).toLong()
            val canCut = cut - clip.start > 200 && clip.end - cut > 200
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton({ replace(clip.copy(end = cut), clip.copy(start = cut)) }, enabled = canCut) { Text("✂ Dividir") }
                TextButton({ replace(clip.copy(start = cut)) }, enabled = canCut) { Text("⇤ Cortar início") }
                TextButton({ replace(clip.copy(end = cut)) }, enabled = canCut) { Text("Cortar fim ⇥") }
                TextButton({ replace(clip, clip) }) { Text("Duplicar") }
                TextButton({ replace() }) { Text("Excluir") }
                TextButton({ move(index - 1) }, enabled = index > 0) { Text("◀ Mover") }
                TextButton({ move(index + 1) }, enabled = index < clips.lastIndex) { Text("Mover ▶") }
                TextButton({ adjust = !adjust }) { Text("Ajustes") }
            }
            if (adjust) Column(Modifier.height(200.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                Control("Velocidade", clip.speed, 0.25f..4f) { replace(clip.copy(speed = it)) }
                Control("Brilho", clip.brightness, -0.5f..0.5f) { replace(clip.copy(brightness = it)) }
                Control("Contraste", clip.contrast, -0.5f..0.5f) { replace(clip.copy(contrast = it)) }
                Control("Saturação", clip.saturation, -100f..100f) { replace(clip.copy(saturation = it)) }
                Control("Desfoque", clip.blur, 0f..15f) { replace(clip.copy(blur = it)) }
                Control("Rotação", clip.rotation, -180f..180f) { replace(clip.copy(rotation = it)) }
                Row { Text("Vertical 9:16  "); Switch(vertical, { vertical = it }) }
            }
        }
    }
}

@Composable
fun Block(clip: Clip, selected: Boolean) {
    val ctx = LocalContext.current
    val thumb by produceState<Bitmap?>(null, clip.uri, clip.start) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val r = MediaMetadataRetriever()
                r.setDataSource(ctx, clip.uri)
                val b = r.getScaledFrameAtTime(clip.start * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160)
                r.release()
                b
            }.getOrNull()
        }
    }
    Box(Modifier.width((clip.length() * 0.06f).dp).height(56.dp)
        .background(Color(0xFF3B2A6B))
        .border(2.dp, if (selected) Color.White else Color.Black)) {
        thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Text("%.1fs".format(clip.length() / 1000f), Modifier.align(Alignment.BottomStart).background(Color(0x99000000)), color = Color.White)
    }
}

@Composable
fun Control(label: String, value: Float, range: ClosedFloatingPointRange<Float>, set: (Float) -> Unit) {
    Text("$label: %.2f".format(value))
    Slider(value, set, valueRange = range)
}

@Composable
fun Preview(clip: Clip, position: Long, playing: Boolean, onTick: (Long) -> Unit, onEnd: () -> Unit) {
    val ctx = LocalContext.current
    val tick by rememberUpdatedState(onTick)
    val end by rememberUpdatedState(onEnd)
    val player = remember {
        ExoPlayer.Builder(ctx).build().apply {
            setVideoEffects(clip.videoEffects())
            setMediaItem(clip.mediaItem())
            setPlaybackSpeed(clip.speed)
            prepare()
            seekTo(position)
        }
    }
    DisposableEffect(Unit) { onDispose { player.release() } }
    LaunchedEffect(playing) {
        if (!playing) player.pause() else {
            player.play()
            while (true) {
                if (player.playbackState == Player.STATE_ENDED) { end(); break }
                tick(player.currentPosition)
                delay(30)
            }
        }
    }
    LaunchedEffect(position) { if (!playing) player.seekTo(position) }
    AndroidView({ PlayerView(it).also { v -> v.useController = false; v.player = player } }, Modifier.fillMaxSize())
}
