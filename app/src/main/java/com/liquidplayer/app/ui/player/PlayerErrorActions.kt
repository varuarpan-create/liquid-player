package com.liquidplayer.app.ui.player

import android.content.Intent
import android.net.Uri
import androidx.media3.common.util.UnstableApi

/**
 * Cheap pre-flight read check. A content:// uri whose grant is gone fails deep inside the
 * engine and used to leave the spinner up; fail fast with a message the user can act on.
 */
internal fun PlayerActivity.accessError(uriKey: String): String? {
    val uri = Uri.parse(uriKey)
    return when (uri.scheme?.lowercase()) {
        "content" -> {
            val ok = runCatching {
                contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
            }.getOrDefault(false)
            if (ok) null else "The app cannot read this file any more. The storage permission " +
                "was revoked or the file was moved. Pick it again from the gallery, or grant " +
                "video access in Android Settings > Apps > XPlayer > Permissions."
        }
        "file" -> {
            val path = uri.path ?: return null
            if (java.io.File(path).canRead()) null else "This file is not readable by the app " +
                "(it was moved, deleted, or sits in a folder Android no longer allows access to)."
        }
        else -> null
    }
}

/** Error-card and external-player actions for PlayerActivity. */
@UnstableApi
internal fun PlayerActivity.openExternally() {
    val uri = uris.getOrNull(ui.index) ?: return
    val mime = mimes.getOrElse(ui.index) { "video/*" }.ifBlank { "video/*" }
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(Uri.parse(uri), mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    val chooser = Intent.createChooser(intent, "Open with")
    runCatching { startActivity(chooser) }
        .onFailure { ui.hud = "No other app can open this file" }
}

@UnstableApi
internal fun PlayerActivity.launchExternalVlc() {
    val uri = uris.getOrNull(ui.index) ?: return
    val mime = mimes.getOrElse(ui.index) { "video/*" }.ifBlank { "video/*" }
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(Uri.parse(uri), mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        .setPackage("org.videolan.vlc")
    runCatching { startActivity(intent) }
        .onFailure {
            ui.error = "The VLC app is not installed. Install VLC from Play Store, or use Open externally."
            ui.canTryVlc = false
        }
}

@UnstableApi
internal fun PlayerActivity.tryVlcForCurrent() {
    val index = ui.index
    ui.error = null
    engineCoordinator.forceVlcIndex = index
    engineCoordinator.vlcTriedFor = index
    if (vlcActive) {
        launchExternalVlc()
        return
    }
    if (!applyEngineFor(index)) {
        ui.error = "The built-in LibVLC engine is not available on this device, so this file " +
            "can only be opened with another player. Use Open externally."
        ui.canTryVlc = false
        ui.canSoftware = false
        return
    }
    ui.isBuffering = true
    startVlc(uris[index], app.playback.entryFor(uris[index]), app.settings.state.value)
}

/** Kept for the error card action: both engines already decode in software. */
@UnstableApi
internal fun PlayerActivity.useSoftwareDecoderNow() {
    ui.canSoftware = false
    if (vlcActive) {
        ui.error = null
        ui.isBuffering = true
        ui.hud = "LibVLC software decoding"
        ui.hudUntil = System.currentTimeMillis() + 1600
        vlc?.forceSoftware()
        return
    }
    val index = ui.index
    val at = if (resumeCtl.pendingTarget > 0L) resumeCtl.pendingTarget
        else if (isPlayerInitialized()) player.currentPosition.coerceAtLeast(0L) else 0L
    ui.error = null
    handOffToVlc(index, at, "Trying VLC engine")
}
