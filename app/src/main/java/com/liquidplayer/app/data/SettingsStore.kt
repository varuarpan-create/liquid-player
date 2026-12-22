package com.liquidplayer.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class AppSettings(
    val seekSeconds: Int = 10,
    val longPressSpeed: Float = 2.0f,
    val autoplayNext: Boolean = true,
    /** LibVLC precise seeking: decode to the exact timestamp instead of the nearest keyframe. */
    val exactSeek: Boolean = true,
    val resumeMode: ResumeMode = ResumeMode.ASK,
    val defaultSpeed: Float = 1.0f,
    val defaultAspect: String = "Fit",
    val amoled: Boolean = true,
    val accentIndex: Int = 0,
    val subtitlesEnabled: Boolean = true,
    val subtitleSizeIndex: Int = 1,
    /** 0 = White, 1 = Yellow, 2 = Cyan, 3 = Green. */
    val subtitleColorIndex: Int = 0,
    /** 0 = None, 1 = Outline, 2 = Drop shadow. */
    val subtitleEdgeIndex: Int = 1,
    /** Subtitle background opacity in percent (0..100). */
    val subtitleBgOpacity: Int = 60,
    val gesturesEnabled: Boolean = true,
    val brightnessGesture: Boolean = true,
    val volumeGesture: Boolean = true,
    val gridColumns: Int = 2,
    val layout: LayoutMode = LayoutMode.GRID,
    val sortOrder: SortOrder = SortOrder.DATE_ADDED,
    val sortAscending: Boolean = false,
    val loopSingle: Boolean = false,
    val autoRefresh: Boolean = true,
    /** false: left = Volume, right = Brightness. true: left = Brightness, right = Volume. */
    val swapGestureSides: Boolean = false,
    /** Continue audio in a MediaSessionService with a notification when the app leaves foreground. */
    val audioOnlyBackground: Boolean = false
)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "lp_settings")

class SettingsStore(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(AppSettings())
    val state: StateFlow<AppSettings> = _state.asStateFlow()
    val current: AppSettings get() = _state.value
    private var loaded = false

    private object Keys {
        val seek = intPreferencesKey("seek")
        val longPress = floatPreferencesKey("longPress")
        val autoplay = booleanPreferencesKey("autoplay")
        val exactSeek = booleanPreferencesKey("exactSeek")
        val resume = stringPreferencesKey("resume")
        val speed = floatPreferencesKey("speed")
        val aspect = stringPreferencesKey("aspect")
        val amoled = booleanPreferencesKey("amoled")
        val accent = intPreferencesKey("accent")
        val subs = booleanPreferencesKey("subs")
        val subSize = intPreferencesKey("subSize")
        val subColor = intPreferencesKey("subColor")
        val subEdge = intPreferencesKey("subEdge")
        val subBg = intPreferencesKey("subBg")
        val gestures = booleanPreferencesKey("gestures")
        val bright = booleanPreferencesKey("bright")
        val vol = booleanPreferencesKey("vol")
        val cols = intPreferencesKey("cols")
        val layout = stringPreferencesKey("layout")
        val sort = stringPreferencesKey("sort")
        val sortAsc = booleanPreferencesKey("sortAsc")
        val loop = booleanPreferencesKey("loop")
        val refresh = booleanPreferencesKey("refresh")
        val swapSides = booleanPreferencesKey("swapSides")
        val bgAudio = booleanPreferencesKey("bgAudio")
    }

    suspend fun preload() {
        val p = context.dataStore.data.first()
        val d = AppSettings()
        _state.value = AppSettings(
            seekSeconds = p[Keys.seek] ?: d.seekSeconds,
            longPressSpeed = p[Keys.longPress] ?: d.longPressSpeed,
            autoplayNext = p[Keys.autoplay] ?: d.autoplayNext,
            exactSeek = p[Keys.exactSeek] ?: d.exactSeek,
            resumeMode = p[Keys.resume]?.let { runCatching { ResumeMode.valueOf(it) }.getOrNull() } ?: d.resumeMode,
            defaultSpeed = p[Keys.speed] ?: d.defaultSpeed,
            defaultAspect = p[Keys.aspect] ?: d.defaultAspect,
            // Playback is always software-decoded now; the old "decoder" key is ignored and
            // simply stops being written.
            amoled = p[Keys.amoled] ?: d.amoled,
            accentIndex = p[Keys.accent] ?: d.accentIndex,
            subtitlesEnabled = p[Keys.subs] ?: d.subtitlesEnabled,
            subtitleSizeIndex = p[Keys.subSize] ?: d.subtitleSizeIndex,
            subtitleColorIndex = p[Keys.subColor] ?: d.subtitleColorIndex,
            subtitleEdgeIndex = p[Keys.subEdge] ?: d.subtitleEdgeIndex,
            subtitleBgOpacity = p[Keys.subBg] ?: d.subtitleBgOpacity,
            gesturesEnabled = p[Keys.gestures] ?: d.gesturesEnabled,
            brightnessGesture = p[Keys.bright] ?: d.brightnessGesture,
            volumeGesture = p[Keys.vol] ?: d.volumeGesture,
            gridColumns = p[Keys.cols] ?: d.gridColumns,
            layout = p[Keys.layout]?.let { runCatching { LayoutMode.valueOf(it) }.getOrNull() } ?: d.layout,
            sortOrder = p[Keys.sort]?.let { runCatching { SortOrder.valueOf(it) }.getOrNull() } ?: d.sortOrder,
            sortAscending = p[Keys.sortAsc] ?: d.sortAscending,
            loopSingle = p[Keys.loop] ?: d.loopSingle,
            autoRefresh = p[Keys.refresh] ?: d.autoRefresh,
            swapGestureSides = p[Keys.swapSides] ?: d.swapGestureSides,
            audioOnlyBackground = p[Keys.bgAudio] ?: d.audioOnlyBackground
        )
        loaded = true
    }

    suspend fun ensureLoaded() = preload()

    private fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_state.value)
        _state.value = next
        scope.launch { persist(next) }
    }

    private suspend fun persist(s: AppSettings) {
        context.dataStore.edit { p ->
            p[Keys.seek] = s.seekSeconds
            p[Keys.longPress] = s.longPressSpeed
            p[Keys.autoplay] = s.autoplayNext
            p[Keys.exactSeek] = s.exactSeek
            p[Keys.resume] = s.resumeMode.name
            p[Keys.speed] = s.defaultSpeed
            p[Keys.aspect] = s.defaultAspect
            p[Keys.amoled] = s.amoled
            p[Keys.accent] = s.accentIndex
            p[Keys.subs] = s.subtitlesEnabled
            p[Keys.subSize] = s.subtitleSizeIndex
            p[Keys.subColor] = s.subtitleColorIndex
            p[Keys.subEdge] = s.subtitleEdgeIndex
            p[Keys.subBg] = s.subtitleBgOpacity
            p[Keys.gestures] = s.gesturesEnabled
            p[Keys.bright] = s.brightnessGesture
            p[Keys.vol] = s.volumeGesture
            p[Keys.cols] = s.gridColumns
            p[Keys.layout] = s.layout.name
            p[Keys.sort] = s.sortOrder.name
            p[Keys.sortAsc] = s.sortAscending
            p[Keys.loop] = s.loopSingle
            p[Keys.refresh] = s.autoRefresh
            p[Keys.swapSides] = s.swapGestureSides
            p[Keys.bgAudio] = s.audioOnlyBackground
        }
    }

    fun setSeekSeconds(v: Int) = update { it.copy(seekSeconds = v) }
    fun setLongPressSpeed(v: Float) = update { it.copy(longPressSpeed = v) }
    fun setAutoplayNext(v: Boolean) = update { it.copy(autoplayNext = v) }
    fun setExactSeek(v: Boolean) = update { it.copy(exactSeek = v) }
    fun setResumeMode(v: ResumeMode) = update { it.copy(resumeMode = v) }
    fun setDefaultSpeed(v: Float) = update { it.copy(defaultSpeed = v) }
    fun setDefaultAspect(v: String) = update { it.copy(defaultAspect = v) }
    fun setAmoled(v: Boolean) = update { it.copy(amoled = v) }
    fun setAccent(v: Int) = update { it.copy(accentIndex = v) }
    fun setSubtitles(v: Boolean) = update { it.copy(subtitlesEnabled = v) }
    fun setSubtitleSize(v: Int) = update { it.copy(subtitleSizeIndex = v) }
    fun setSubtitleColor(v: Int) = update { it.copy(subtitleColorIndex = v.coerceIn(0, 3)) }
    fun setSubtitleEdge(v: Int) = update { it.copy(subtitleEdgeIndex = v.coerceIn(0, 2)) }
    fun setSubtitleBgOpacity(v: Int) = update { it.copy(subtitleBgOpacity = v.coerceIn(0, 100)) }
    fun setGestures(v: Boolean) = update { it.copy(gesturesEnabled = v) }
    fun setBrightnessGesture(v: Boolean) = update { it.copy(brightnessGesture = v) }
    fun setVolumeGesture(v: Boolean) = update { it.copy(volumeGesture = v) }
    fun setGridColumns(v: Int) = update { it.copy(gridColumns = v.coerceIn(1, 4)) }
    fun setLayout(v: LayoutMode) = update { it.copy(layout = v) }
    fun setSort(v: SortOrder) = update { it.copy(sortOrder = v) }
    fun setSortAscending(v: Boolean) = update { it.copy(sortAscending = v) }
    fun setLoopSingle(v: Boolean) = update { it.copy(loopSingle = v) }
    fun setAutoRefresh(v: Boolean) = update { it.copy(autoRefresh = v) }
    fun setSwapGestureSides(v: Boolean) = update { it.copy(swapGestureSides = v) }
    fun setAudioOnlyBackground(v: Boolean) = update { it.copy(audioOnlyBackground = v) }
}
