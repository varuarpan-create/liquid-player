package com.liquidplayer.app.ui.player

import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException

/** Decode-failure classification, automatic engine repair and user-facing error text. */
@UnstableApi
internal fun PlayerActivity.isDecodeFailure(error: PlaybackException): Boolean = when (error.errorCode) {
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> true
    PlaybackException.ERROR_CODE_UNSPECIFIED -> error.cause != null
    else -> false
}

/**
 * Tries to fix a broken file without the user touching Settings: hand the file to LibVLC.
 */
@UnstableApi
internal fun PlayerActivity.autoRepair(error: PlaybackException): Boolean {
    val index = ui.index
    if (engineCoordinator.vlcTriedFor != index) {
        engineCoordinator.vlcTriedFor = index
        val at = if (resumeCtl.pendingTarget > 0L) resumeCtl.pendingTarget
            else if (isPlayerInitialized()) player.currentPosition.coerceAtLeast(0L) else 0L
        if (handOffToVlc(index, at, "Switching to VLC engine")) return true
    }
    return false
}

/**
 * One sentence about what this specific phone can actually do with HEVC, so the error
 * is not a generic "codec not supported".
 */
@UnstableApi
internal fun PlayerActivity.hevcDiagnosis(): String {
    val s = hevcSupport
    val width = widths.getOrElse(ui.index) { 0 }
    val res = when {
        width >= 3840 -> "4K "
        width >= 2560 -> "1440p "
        width >= 1920 -> "1080p "
        else -> ""
    }
    val capability = when {
        s.hardwareMain10 -> "this phone has a 10-bit HEVC (Main10) hardware decoder, so the file must be a profile or level it does not cover"
        s.hardwareDecoder -> "this phone's HEVC hardware decoder covers 8-bit Main only, so a 10-bit (Main10/HDR) file has to be decoded on the CPU"
        s.softwareDecoder -> "this phone lists no hardware HEVC decoder, only the CPU one"
        else -> "this phone has no HEVC decoder at all, so every HEVC file needs LibVLC's decoder"
    }
    val slow = if (width >= 3840 && !s.hardwareMain10) {
        " 4K in software decoding usually cannot keep up in real time. "
    } else ""
    val decoders = if (s.decoderNames.isEmpty()) "" else " Decoders: ${s.decoderNames.joinToString(", ")}."
    // Cache only: describeError runs on the main thread and must not open the container.
    val track = hevcFileInfo(ui.index)?.let { " File track: ${it.summary()}." } ?: ""
    return "HEVC${if (res.isEmpty()) "" else " $res"}: $capability.$slow$decoders$track "
}

@UnstableApi
internal fun PlayerActivity.describeError(error: PlaybackException): String {
    val code = error.errorCodeName
    val dec = error.cause as? MediaCodecDecoderException
    val codec = dec?.codecInfo?.name
    val mime = dec?.codecInfo?.mimeType
    return when (error.errorCode) {
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED -> buildString {
            append("This device's video decoder ")
            if (codec != null) append("($codec) ")
            append("could not decode this file")
            if (mime != null) append(" · $mime")
            append(". ")
            val tried = ArrayList<String>()
            if (swTriedFor == ui.index) tried.add("software decoding")
            if (engineCoordinator.vlcTriedFor == ui.index) tried.add("the VLC engine")
            if (tried.isNotEmpty()) {
                append("Already tried ")
                append(tried.joinToString(" and "))
                append(". ")
            }
            if (isHevc(ui.index)) append(hevcDiagnosis())
            append("Some codecs are not decodable on this device. ($code)")
        }
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ->
            "No decoder for this video track on this device" +
                (mime?.let { " ($it)" } ?: "") + ". The VLC engine was tried too. ($code)"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ->
            "The container of this file is damaged or unsupported. Try the VLC engine or another player. ($code)"
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
            "The file is missing or was moved. Rescan the library."
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION ->
            "No permission to read this file."
        PlaybackException.ERROR_CODE_UNSPECIFIED ->
            "Playback failed. The file may use a codec this build does not support ($code)."
        else -> "Playback error $code"
    }
}
