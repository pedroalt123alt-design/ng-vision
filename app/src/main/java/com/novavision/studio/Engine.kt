package com.novavision.studio

import android.content.*
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.common.*
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.effect.*
import androidx.media3.transformer.*
import java.io.File

data class Clip(
    val uri: Uri, val start: Long, val end: Long, val speed: Float = 1f,
    val brightness: Float = 0f, val contrast: Float = 0f, val saturation: Float = 0f,
    val blur: Float = 0f, val rotation: Float = 0f
)

fun Clip.mediaItem() = MediaItem.Builder().setUri(uri).setClippingConfiguration(
    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start).setEndPositionMs(end).build()
).build()

fun Clip.videoEffects(): List<Effect> = buildList {
    if (brightness != 0f) add(Brightness(brightness))
    if (contrast != 0f) add(Contrast(contrast))
    if (saturation != 0f) add(HslAdjustment.Builder().adjustSaturation(saturation).build())
    if (blur > 0f) add(GaussianBlur(blur))
    if (rotation != 0f) add(ScaleAndRotateTransformation.Builder().setRotationDegrees(rotation).build())
}

fun export(ctx: Context, clips: List<Clip>, height: Int, vertical: Boolean, done: (String) -> Unit): Transformer {
    val long = height * 16 / 9
    val size = Presentation.createForWidthAndHeight(
        if (vertical) height else long, if (vertical) long else height, Presentation.LAYOUT_SCALE_TO_FIT)
    val items = clips.map { c ->
        val audio = SonicAudioProcessor().apply { setSpeed(c.speed) }
        val video = c.videoEffects() + SpeedChangeEffect(c.speed) + size
        EditedMediaItem.Builder(c.mediaItem()).setEffects(Effects(listOf(audio), video)).build()
    }
    val file = File(ctx.cacheDir, "nova_${System.currentTimeMillis()}.mp4")
    val t = Transformer.Builder(ctx).setVideoMimeType(MimeTypes.VIDEO_H264)
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, result: ExportResult) = done(save(ctx, file))
            override fun onError(composition: Composition, result: ExportResult, e: ExportException) {
                file.delete(); done("Erro: ${e.errorCodeName}")
            }
        }).build()
    t.start(Composition.Builder(EditedMediaItemSequence(items)).build(), file.path)
    return t
}

private fun save(ctx: Context, file: File): String = runCatching {
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/NovaVision")
    }
    val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)!!
    ctx.contentResolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
    file.delete()
    "Salvo em Movies/NovaVision"
}.getOrElse { "Erro ao salvar: ${it.message}" }

/** Lê os nomes internos (chunks "tdmn") de um .ffx. Não converte valores nem keyframes. */
fun readFfx(b: ByteArray): List<String> {
    val s = String(b, Charsets.ISO_8859_1)
    require(s.startsWith("RIFX")) { "Não é um FFX válido" }
    return Regex("tdmn").findAll(s).mapNotNull { m ->
        val from = m.range.last + 5
        if (from >= s.length) null else s.substring(from, minOf(from + 40, s.length)).substringBefore('\u0000')
    }.filter { it.startsWith("ADBE ") || it.contains(" ") }.distinct().toList()
}
