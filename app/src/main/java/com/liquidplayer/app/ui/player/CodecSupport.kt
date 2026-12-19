package com.liquidplayer.app.ui.player

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.util.Log

/**
 * Reads what the device's MediaCodec stack actually advertises.
 *
 * This exists because "does this phone support HEVC" is not a yes/no fact:
 *  - a phone can have no HEVC decoder at all (then ExoPlayer can never play HEVC),
 *  - it can have a hardware HEVC decoder that only does 8-bit Main profile (10-bit
 *    Main10 files then fail at decoder init or decode nothing),
 *  - or it can only offer the platform software decoder (c2.android.hevc.decoder), which
 *    works but is CPU bound: fine for 1080p, often too slow for 4K.
 *
 * Knowing this up front lets the player send HEVC straight to LibVLC (which brings its
 * own decoders) instead of failing once on ExoPlayer first.
 */
// HEVC profile idc (MediaCodecInfo.CodecProfileLevel). Main10 variants are what 10-bit / HDR
// files use. File level, not inside the object, so HevcFileInfo can read them too.
private const val HEVC_PROFILE_MAIN = 1
private const val HEVC_PROFILE_MAIN10 = 2
private const val HEVC_PROFILE_MAIN_STILL = 3
private const val HEVC_PROFILE_MAIN10_HDR10 = 4096
private const val HEVC_PROFILE_MAIN10_HDR10_PLUS = 8192

object CodecSupport {

    const val MIME_HEVC = "video/hevc"

    private val SOFTWARE_PREFIXES = listOf("c2.android.", "omx.google.", "c2.google.", "omx.ffmpeg.")

    data class HevcSupport(
        val hardwareDecoder: Boolean,
        val hardwareMain10: Boolean,
        val softwareDecoder: Boolean,
        val softwareMain10: Boolean,
        val decoderNames: List<String>
    ) {
        val anyDecoder: Boolean get() = hardwareDecoder || softwareDecoder

        /** No decoder at all: ExoPlayer is a guaranteed dead end for HEVC here. */
        val hopelessForExo: Boolean get() = !anyDecoder

        /** Nothing on this phone advertises 10-bit (Main10) HEVC, so ExoPlayer cannot decode it. */
        val hopelessForTenBit: Boolean get() = !hardwareMain10 && !softwareMain10

        /**
         * True when this phone's hardware decoders cover the file's HEVC profile. A 10-bit
         * (Main10) file needs a hardware Main10 decoder; unknown file profile counts as covered.
         */
        fun hardwareCovers(info: HevcFileInfo?): Boolean {
            if (!hardwareDecoder) return false
            if (info != null && info.isTenBit && !hardwareMain10) return false
            return true
        }

        /** True when the hardware path cannot decode this file and a software path is needed. */
        fun needsSoftwareFallback(info: HevcFileInfo?): Boolean = !hardwareCovers(info)

        fun summary(): String = when {
            hardwareMain10 -> "HEVC 10-bit hardware"
            hardwareDecoder && softwareMain10 -> "HEVC 8-bit hardware + 10-bit software"
            hardwareDecoder -> "HEVC 8-bit hardware only"
            softwareMain10 -> "HEVC 10-bit software only"
            softwareDecoder -> "HEVC software only"
            else -> "no HEVC decoder"
        }
    }

    fun isSoftwareCodec(name: String): Boolean {
        val n = name.lowercase()
        return SOFTWARE_PREFIXES.any { n.startsWith(it) }
    }

    /** True when at least one non-software decoder advertises [mime]. */
    fun hasHardwareDecoder(mime: String): Boolean = runCatching {
        MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.any { info ->
            !info.isEncoder && info.supportedTypes.any { it.equals(mime, true) } && !isSoftwareCodecInfo(info)
        }
    }.getOrDefault(false)

    private fun isSoftwareCodecInfo(info: MediaCodecInfo): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.isSoftwareOnly else isSoftwareCodec(info.name)
    } catch (t: Throwable) {
        isSoftwareCodec(info.name)
    }

    private fun isHardwareCodecInfo(info: MediaCodecInfo): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.isHardwareAccelerated else !isSoftwareCodec(info.name)
    } catch (t: Throwable) {
        !isSoftwareCodec(info.name)
    }

    @Volatile
    private var hevcCache: HevcSupport? = null

    /** Last probe result, or null when it has not run yet. Never blocks the main thread. */
    fun cachedHevc(): HevcSupport? = hevcCache

    fun hevc(): HevcSupport = hevcCache ?: synchronized(this) {
        hevcCache ?: probeHevc().also { hevcCache = it }
    }

    private fun probeHevc(): HevcSupport {
        var hardware = false
        var hardwareMain10 = false
        var software = false
        var softwareMain10 = false
        val names = ArrayList<String>()
        runCatching {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.forEach { info ->
                if (info.isEncoder) return@forEach
                if (!info.supportedTypes.any { it.equals(MIME_HEVC, true) }) return@forEach
                names.add(info.name)
                val hw = isHardwareCodecInfo(info)
                if (hw) hardware = true else software = true
                val profiles = runCatching { info.getCapabilitiesForType(MIME_HEVC).profileLevels }
                    .getOrDefault(emptyArray())
                val main10 = profiles.any { p -> isMain10Profile(p.profile) }
                if (main10) {
                    if (hw) hardwareMain10 = true else softwareMain10 = true
                }
            }
        }.onFailure { Log.w("CodecSupport", "MediaCodecList probe failed", it) }

        val support = HevcSupport(hardware, hardwareMain10, software, softwareMain10, names)
        Log.i("CodecSupport", "HEVC: ${support.summary()} ${names.joinToString()}")
        return support
    }

    fun isMain10Profile(profile: Int): Boolean =
        profile == HEVC_PROFILE_MAIN10 ||
            profile == HEVC_PROFILE_MAIN10_HDR10 ||
            profile == HEVC_PROFILE_MAIN10_HDR10_PLUS

    /**
     * What the HEVC track inside this file actually is, read from the container header only
     * (MediaExtractor stops at the track metadata, it never decodes anything).
     *
     * This is the missing half of the routing decision: [hevc] says what the phone can decode,
     * this says whether the file needs more than that. A 10-bit (Main10) file on a phone whose
     * only HEVC decoders advertise 8-bit Main is a guaranteed ExoPlayer failure, so it can go to
     * LibVLC without burning a startup attempt on it first.
     *
     * Returns null when the container does not expose the profile (many MKV files): unknown is
     * treated as "try ExoPlayer", never as "unsupported".
     */
    fun probeHevcFile(context: Context, uri: Uri): HevcFileInfo? {
        val extractor = runCatching { MediaExtractor() }.getOrNull() ?: return null
        return try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val format = runCatching { extractor.getTrackFormat(i) }.getOrNull() ?: continue
                val mime = runCatching { format.getString(MediaFormat.KEY_MIME) }.getOrNull() ?: continue
                if (!mime.equals(MIME_HEVC, true)) continue
                val codecString = runCatching { format.getString("codecs-string") }.getOrNull()
                var profile = runCatching { format.getInteger(MediaFormat.KEY_PROFILE) }.getOrDefault(0)
                if (profile == 0 && codecString != null) {
                    profile = codecString.split('.').getOrNull(1)?.toIntOrNull() ?: 0
                }
                val level = runCatching { format.getInteger(MediaFormat.KEY_LEVEL) }.getOrDefault(0)
                val width = runCatching { format.getInteger(MediaFormat.KEY_WIDTH) }.getOrDefault(0)
                val height = runCatching { format.getInteger(MediaFormat.KEY_HEIGHT) }.getOrDefault(0)
                val headerBitDepth = runCatching { format.getInteger("bit-depth") }.getOrDefault(0)
                val bitDepth = when {
                    headerBitDepth > 0 -> headerBitDepth
                    isMain10Profile(profile) || profile == HEVC_PROFILE_MAIN10 -> 10
                    profile == HEVC_PROFILE_MAIN -> 8
                    else -> 0
                }
                return HevcFileInfo(profile, bitDepth, level, width, height, codecString)
            }
            null
        } catch (t: Throwable) {
            Log.w("CodecSupport", "HEVC header probe failed for $uri", t)
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    data class HevcFileInfo(
        val profileIdc: Int,
        val bitDepth: Int,
        val levelIdc: Int,
        val width: Int,
        val height: Int,
        val codecString: String?
    ) {
        val isTenBit: Boolean get() = bitDepth >= 10 || isMain10Profile(profileIdc) || profileIdc == HEVC_PROFILE_MAIN10

        fun label(): String {
            val p = when {
                profileIdc == HEVC_PROFILE_MAIN10_HDR10_PLUS -> "Main10 HDR10+"
                profileIdc == HEVC_PROFILE_MAIN10_HDR10 -> "Main10 HDR10"
                profileIdc == HEVC_PROFILE_MAIN10 -> "Main10 (10-bit)"
                profileIdc == HEVC_PROFILE_MAIN -> "Main (8-bit)"
                profileIdc == HEVC_PROFILE_MAIN_STILL -> "Main Still"
                else -> "unknown profile"
            }
            val bits = if (bitDepth > 0) " $bitDepth-bit" else ""
            val res = if (width > 0 && height > 0) " ${width}x$height" else ""
            val lvl = if (levelIdc > 0) " level=$levelIdc" else ""
            return "HEVC $p$bits$res$lvl"
        }

        fun summary(): String = buildString {
            append(label())
            if (codecString != null) append(" ($codecString)")
        }
    }

    /** HEVC profile id is not exposed by Media3 here; the codec string carries it: hvc1.2.4... */
    fun isTenBitCodecString(codecString: String?): Boolean {
        val s = codecString ?: return false
        // e.g. "hvc1.2.4.L120.B0" / "hev1.2.4.L120.B0" -> profile_idc 2 == Main10
        val parts = s.split('.')
        if (parts.size < 2) return false
        return parts[1].toIntOrNull() == 2
    }

    fun profileName(codecString: String?): String {
        val s = codecString ?: return "HEVC"
        val parts = s.split('.')
        val profile = parts.getOrNull(1)?.toIntOrNull()
        return when (profile) {
            HEVC_PROFILE_MAIN -> "HEVC Main (8-bit)"
            HEVC_PROFILE_MAIN10 -> "HEVC Main10 (10-bit)"
            HEVC_PROFILE_MAIN_STILL -> "HEVC Main Still"
            HEVC_PROFILE_MAIN10_HDR10 -> "HEVC Main10 HDR10"
            HEVC_PROFILE_MAIN10_HDR10_PLUS -> "HEVC Main10 HDR10+"
            else -> "HEVC"
        }
    }
}
