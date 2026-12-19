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
    val resumeMode: ResumeMode = ResumeMode.ASK,
    val defaultSpeed: Float = 1.0f,
    val defaultAspect: String = "Fit",
    val decoder: DecoderMode = DecoderMode.AUTO,
    val amoled: Boolean = true,
    val accentIndex: Int = 0,
    val subtitlesEnabled: Boolean = true,
    val subtitleSizeIndex: Int = 1,
    val gesturesEnabled: Boolean = true,
    val brightnessGesture: Boolean = true,
    val volumeGesture: Boolean = true,
    val gridColumns: Int = 2,
    val layout: LayoutMode = LayoutMode.GRID,
    val sortOrder: SortOrder = SortOrder.DATE_ADDED,
    val sortAscending: Boolean = false,
    val loopSingle: Boolean = false,
    val autoRefresh: Boolean = true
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
        val resume = stringPreferencesKey("resume")
        val speed = floatPreferencesKey("speed")
        val aspect = stringPreferencesKey("aspect")
        val decoder = stringPreferencesKey("decoder")
        val amoled = booleanPreferencesKey("amoled")
        val accent = intPreferencesKey("accent")
        val subs = booleanPreferencesKey("subs")
        val subSize = intPreferencesKey("subSize")
        val gestures = booleanPreferencesKey("gestures")
        val bright = booleanPreferencesKey("bright")
        val vol = booleanPreferencesKey("vol")
        val cols = intPreferencesKey("cols")
        val layout = stringPreferencesKey("layout")
        val sort = stringPreferencesKey("sort")
        val sortAsc = booleanPreferencesKey("sortAsc")
        val loop = booleanPreferencesKey("loop")
        val refresh = booleanPreferencesKey("refresh")
    }

    suspend fun preload() {
        val p = context.dataStore.data.first()
        val d = AppSettings()
        _state.value = AppSettings(
            seekSeconds = p[Keys.seek] ?: d.seekSeconds,
            longPressSpeed = p[Keys.longPress] ?: d.longPressSpeed,
            autoplayNext = p[Keys.autoplay] ?: d.autoplayNext,
            resumeMode = p[Keys.resume]?.let { runCatching { ResumeMode.valueOf(it) }.getOrNull() } ?: d.resumeMode,
            defaultSpeed = p[Keys.speed] ?: d.defaultSpeed,
            defaultAspect = p[Keys.aspect] ?: d.defaultAspect,
            decoder = parseDecoder(p[Keys.decoder]) ?: d.decoder,
            amoled = p[Keys.amoled] ?: d.amoled,
            accentIndex = p[Keys.accent] ?: d.accentIndex,
            subtitlesEnabled = p[Keys.subs] ?: d.subtitlesEnabled,
            subtitleSizeIndex = p[Keys.subSize] ?: d.subtitleSizeIndex,
            gesturesEnabled = p[Keys.gestures] ?: d.gesturesEnabled,
            brightnessGesture = p[Keys.bright] ?: d.brightnessGesture,
            volumeGesture = p[Keys.vol] ?: d.volumeGesture,
            gridColumns = p[Keys.cols] ?: d.gridColumns,
            layout = p[Keys.layout]?.let { runCatching { LayoutMode.valueOf(it) }.getOrNull() } ?: d.layout,
            sortOrder = p[Keys.sort]?.let { runCatching { SortOrder.valueOf(it) }.getOrNull() } ?: d.sortOrder,
            sortAscending = p[Keys.sortAsc] ?: d.sortAscending,
            loopSingle = p[Keys.loop] ?: d.loopSingle,
            autoRefresh = p[Keys.refresh] ?: d.autoRefresh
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
            p[Keys.resume] = s.resumeMode.name
            p[Keys.speed] = s.defaultSpeed
            p[Keys.aspect] = s.defaultAspect
            p[Keys.decoder] = s.decoder.name
            p[Keys.amoled] = s.amoled
            p[Keys.accent] = s.accentIndex
            p[Keys.subs] = s.subtitlesEnabled
            p[Keys.subSize] = s.subtitleSizeIndex
            p[Keys.gestures] = s.gesturesEnabled
            p[Keys.bright] = s.brightnessGesture
            p[Keys.vol] = s.volumeGesture
            p[Keys.cols] = s.gridColumns
            p[Keys.layout] = s.layout.name
            p[Keys.sort] = s.sortOrder.name
            p[Keys.sortAsc] = s.sortAscending
            p[Keys.loop] = s.loopSingle
            p[Keys.refresh] = s.autoRefresh
        }
    }

    fun setSeekSeconds(v: Int) = update { it.copy(seekSeconds = v) }
    fun setLongPressSpeed(v: Float) = update { it.copy(longPressSpeed = v) }
    fun setAutoplayNext(v: Boolean) = update { it.copy(autoplayNext = v) }
    fun setResumeMode(v: ResumeMode) = update { it.copy(resumeMode = v) }
    fun setDefaultSpeed(v: Float) = update { it.copy(defaultSpeed = v) }
    fun setDefaultAspect(v: String) = update { it.copy(defaultAspect = v) }
    fun setDecoder(v: DecoderMode) = update { it.copy(decoder = v) }

    companion object {
        /**
         * Reads a saved decoder preference. Old builds saved HW (hardware first with automatic
         * software fallback), SW and the removed HW_PLUS ("Fast") option. Map them to the new
         * modes so an update keeps the user's choice: old HW and HW_PLUS behave like AUTO.
         */
        fun parseDecoder(raw: String?): DecoderMode? = when (raw?.trim()?.uppercase()) {
            "HARDWARE" -> DecoderMode.HARDWARE
            "SOFTWARE", "SW" -> DecoderMode.SOFTWARE
            "AUTO", "HW", "HW_PLUS", "FAST" -> DecoderMode.AUTO
            else -> null
        }
    }
    fun setAmoled(v: Boolean) = update { it.copy(amoled = v) }
    fun setAccent(v: Int) = update { it.copy(accentIndex = v) }
    fun setSubtitles(v: Boolean) = update { it.copy(subtitlesEnabled = v) }
    fun setSubtitleSize(v: Int) = update { it.copy(subtitleSizeIndex = v) }
    fun setGestures(v: Boolean) = update { it.copy(gesturesEnabled = v) }
    fun setBrightnessGesture(v: Boolean) = update { it.copy(brightnessGesture = v) }
    fun setVolumeGesture(v: Boolean) = update { it.copy(volumeGesture = v) }
    fun setGridColumns(v: Int) = update { it.copy(gridColumns = v.coerceIn(1, 4)) }
    fun setLayout(v: LayoutMode) = update { it.copy(layout = v) }
    fun setSort(v: SortOrder) = update { it.copy(sortOrder = v) }
    fun setSortAscending(v: Boolean) = update { it.copy(sortAscending = v) }
    fun setLoopSingle(v: Boolean) = update { it.copy(loopSingle = v) }
    fun setAutoRefresh(v: Boolean) = update { it.copy(autoRefresh = v) }
}
