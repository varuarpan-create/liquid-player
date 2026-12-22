package com.liquidplayer.app.ui.vault

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liquidplayer.app.LiquidApp
import com.liquidplayer.app.data.PlaybackStore
import com.liquidplayer.app.data.VideoItem
import com.liquidplayer.app.ui.components.ChipLabel
import com.liquidplayer.app.ui.components.EmptyState
import com.liquidplayer.app.ui.components.GlassCard
import com.liquidplayer.app.ui.components.GlassIconButton
import com.liquidplayer.app.ui.components.GlassPill
import com.liquidplayer.app.ui.library.VideoListRow
import com.liquidplayer.app.ui.player.PlayerActivity
import com.liquidplayer.app.ui.theme.LocalAccent
import com.liquidplayer.app.ui.theme.TextPrimary
import com.liquidplayer.app.ui.theme.TextSecondary

/**
 * Private folder ("hidden vault"). Videos marked as hidden from the library are listed here.
 * Access is protected by BiometricPrompt when the device supports it; a PIN set by the user
 * is always available as the fallback (and is the only gate on devices without biometrics).
 */
@Composable
fun PrivateFolderScreen(app: LiquidApp, onBack: () -> Unit) {
    val context = LocalContext.current
    val hidden by app.vault.hidden.collectAsStateWithLifecycle()
    val pinHash by app.vault.pinHash.collectAsStateWithLifecycle()
    val videos by app.videos.videos.collectAsStateWithLifecycle()
    val playback by app.playback.entries.collectAsStateWithLifecycle()

    var unlocked by remember { mutableStateOf(false) }
    var pinInput by remember { mutableStateOf("") }
    var firstPin by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var actionTarget by remember { mutableStateOf<VideoItem?>(null) }

    BackHandler { onBack() }

    // Block screenshots and the Recents thumbnail while the private folder is on screen.
    DisposableEffect(Unit) {
        val window = findActivity(context)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    // Lock the vault again as soon as the app goes to the background.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                unlocked = false
                pinInput = ""
                firstPin = null
                error = null
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val hiddenVideos = remember(videos, hidden) {
        videos.filter { hidden.contains(PlaybackStore.canonicalKey(it.uri.toString())) }
            .sortedByDescending { it.dateAddedSec }
    }

    fun tryBiometric() {
        val activity = findFragmentActivity(context)
        if (activity == null) {
            error = "Biometric prompt is not available here. Use your PIN."
            return
        }
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    unlocked = true
                    error = null
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    error = "Biometric unlock failed. Use your PIN."
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock private folder")
            .setSubtitle("Use fingerprint or face")
            .setNegativeButtonText("Use PIN")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
            .build()
        runCatching { prompt.authenticate(info) }
            .onFailure { error = "Biometric prompt is not available. Use your PIN." }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .statusBarsPadding()
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassIconButton(onClick = onBack) {
                Icon(Icons.Rounded.ArrowBack, null, tint = TextPrimary, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Private folder", color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (unlocked) "${hiddenVideos.size} hidden videos"
                    else "Locked · not visible in Video library",
                    color = TextSecondary,
                    fontSize = 11.5.sp
                )
            }
            Icon(Icons.Rounded.Lock, null, tint = LocalAccent.current.primary, modifier = Modifier.size(19.dp))
        }

        when {
            pinHash == null && !unlocked -> {
                // First use: create a PIN (biometric can be added by the system prompt later).
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    GlassCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), contentPadding = 18.dp) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                if (firstPin == null) "Create a PIN for the private folder"
                                else "Confirm your PIN",
                                color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "4 digits. You need this PIN if biometric unlock is not available.",
                                color = TextSecondary, fontSize = 11.5.sp
                            )
                            Spacer(Modifier.height(14.dp))
                            PinField(pinInput) { value ->
                                pinInput = value.filter { it.isDigit() }.take(4)
                                error = null
                            }
                            if (error != null) {
                                Spacer(Modifier.height(8.dp))
                                Text(error!!, color = Color(0xFFFF6B7A), fontSize = 11.5.sp)
                            }
                            Spacer(Modifier.height(14.dp))
                            GlassPill(selected = true, onClick = {
                                val pin = pinInput
                                if (pin.length != 4) {
                                    error = "Enter 4 digits"
                                } else if (firstPin == null) {
                                    firstPin = pin
                                    pinInput = ""
                                } else if (firstPin == pin) {
                                    app.vault.setPin(pin)
                                    firstPin = null
                                    pinInput = ""
                                    unlocked = true
                                } else {
                                    firstPin = null
                                    pinInput = ""
                                    error = "PINs did not match. Try again."
                                }
                            }) {
                                ChipLabel(if (firstPin == null) "Continue" else "Set PIN", true)
                            }
                        }
                    }
                }
            }
            !unlocked -> {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    GlassCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), contentPadding = 18.dp) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Private folder is locked", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(12.dp))
                            val canBio = remember {
                                runCatching {
                                    BiometricManager.from(context)
                                        .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
                                        BiometricManager.BIOMETRIC_SUCCESS
                                }.getOrDefault(false)
                            }
                            if (canBio) {
                                GlassPill(selected = true, onClick = { tryBiometric() }) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Rounded.Fingerprint, null, tint = Color(0xFF0A0A10), modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Unlock with biometrics", color = Color(0xFF0A0A10), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                                Spacer(Modifier.height(14.dp))
                            }
                            PinField(pinInput) { value ->
                                pinInput = value.filter { it.isDigit() }.take(4)
                                error = null
                            }
                            if (error != null) {
                                Spacer(Modifier.height(8.dp))
                                Text(error!!, color = Color(0xFFFF6B7A), fontSize = 11.5.sp)
                            }
                            Spacer(Modifier.height(12.dp))
                            GlassPill(onClick = {
                                if (app.vault.verifyPin(pinInput)) {
                                    unlocked = true
                                    pinInput = ""
                                    error = null
                                } else {
                                    error = "Wrong PIN"
                                    pinInput = ""
                                }
                            }) { ChipLabel("Unlock with PIN", false) }
                        }
                    }
                }
            }
            else -> {
                if (hiddenVideos.isEmpty()) {
                    Box(Modifier.fillMaxSize()) {
                        EmptyState(
                            "Private folder is empty",
                            "Long-press a video in the library and choose Hide in private folder."
                        )
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 40.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        item {
                            Text(
                                "Long-press a video to remove it from the private folder.",
                                color = TextSecondary, fontSize = 11.sp,
                                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)
                            )
                        }
                        items(hiddenVideos, key = { it.id }) { video ->
                            VideoListRow(
                                video = video,
                                entry = playback[video.idKey],
                                onClick = {
                                    val idx = hiddenVideos.indexOfFirst { it.id == video.id }.coerceAtLeast(0)
                                    PlayerActivity.launch(context, hiddenVideos, idx)
                                },
                                onLongClick = { actionTarget = video }
                            )
                        }
                    }
                    actionTarget?.let { video ->
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { actionTarget = null },
                            containerColor = Color(0xFF111117),
                            titleContentColor = TextPrimary,
                            textContentColor = TextSecondary,
                            title = { Text("Remove from private folder?", fontSize = 16.sp) },
                            text = { Text("${video.title} will show in the library again.") },
                            confirmButton = {
                                androidx.compose.material3.TextButton(onClick = {
                                    app.vault.unhide(video.uri.toString())
                                    actionTarget = null
                                }) { Text("Remove", color = LocalAccent.current.primary) }
                            },
                            dismissButton = {
                                androidx.compose.material3.TextButton(onClick = { actionTarget = null }) {
                                    Text("Cancel", color = TextSecondary)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PinField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        label = { Text("PIN") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = LocalAccent.current.primary,
            cursorColor = LocalAccent.current.primary,
            focusedTextColor = TextPrimary,
            unfocusedTextColor = TextPrimary
        )
    )
}

private fun findFragmentActivity(context: Context): FragmentActivity? {
    var c: Context? = context
    while (c is ContextWrapper) {
        if (c is FragmentActivity) return c
        c = c.baseContext
    }
    return null
}

private fun findActivity(context: Context): Activity? {
    var c: Context? = context
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
