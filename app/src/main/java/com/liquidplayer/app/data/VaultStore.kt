package com.liquidplayer.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import java.security.MessageDigest

/**
 * Private folder ("hidden vault"): a list of hidden video uris plus an optional PIN hash.
 *
 * Videos are only tagged as hidden here; the files themselves are not moved or deleted, so the
 * library filter can hide them and the vault screen can show them again. Access to the vault
 * screen is protected by BiometricPrompt when available, with the PIN as fallback.
 */
class VaultStore(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Mutex()
    private val _hidden = MutableStateFlow<Set<String>>(emptySet())
    val hidden: StateFlow<Set<String>> = _hidden.asStateFlow()
    private val _pinHash = MutableStateFlow<String?>(null)
    val pinHash: StateFlow<String?> = _pinHash.asStateFlow()

    private val hiddenKey = stringPreferencesKey("hidden")
    private val pinKey = stringPreferencesKey("pin_hash")
    private var loaded = false

    suspend fun preload() = writeLock.withLock {
        if (loaded) return
        val prefs = runCatching { context.vaultDataStore.data.first() }.getOrNull()
        val raw = prefs?.get(hiddenKey)
        val set = LinkedHashSet<String>()
        if (!raw.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) set.add(arr.getString(i))
            }
        }
        _hidden.value = set
        _pinHash.value = prefs?.get(pinKey)?.takeIf { it.isNotBlank() }
        loaded = true
    }

    fun isHidden(uri: String): Boolean = _hidden.value.contains(PlaybackStore.canonicalKey(uri))

    fun hide(uri: String) {
        val key = PlaybackStore.canonicalKey(uri)
        if (_hidden.value.contains(key)) return
        _hidden.value = _hidden.value + key
        scope.launch { flush() }
    }

    fun unhide(uri: String) {
        val key = PlaybackStore.canonicalKey(uri)
        if (!_hidden.value.contains(key)) return
        _hidden.value = _hidden.value - key
        scope.launch { flush() }
    }

    /** True when a PIN has been set for this vault. */
    fun hasPin(): Boolean = !_pinHash.value.isNullOrBlank()

    fun setPin(pin: String) {
        val hash = if (pin.isBlank()) null else hashPin(pin)
        _pinHash.value = hash
        scope.launch { flush() }
    }

    fun verifyPin(pin: String): Boolean {
        val stored = _pinHash.value ?: return false
        return stored == hashPin(pin)
    }

    private fun hashPin(pin: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(("lp-vault:$pin").toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private suspend fun flush() = writeLock.withLock {
        val arr = JSONArray()
        _hidden.value.forEach { arr.put(it) }
        val hiddenJson = arr.toString()
        val pin = _pinHash.value
        runCatching {
            context.vaultDataStore.edit { p ->
                p[hiddenKey] = hiddenJson
                if (pin == null) p.remove(pinKey) else p[pinKey] = pin
            }
        }
    }
}

private val Context.vaultDataStore: DataStore<Preferences> by preferencesDataStore(name = "lp_vault")
