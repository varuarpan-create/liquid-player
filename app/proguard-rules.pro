# ---- Media3 / ExoPlayer / MediaSession ----
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**
-keep class androidx.media3.common.** { *; }
-keep class androidx.media3.exoplayer.** { *; }
-keep class androidx.media3.session.** { *; }
-keep class androidx.media3.ui.** { *; }
-keepclassmembers class androidx.media3.** { *; }

# ---- LibVLC (JNI bridge) ----
-keep class org.videolan.libvlc.** { *; }
-keep class org.videolan.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
-dontwarn org.videolan.**

# ---- Compose / Kotlin ----
-keep class androidx.compose.** { *; }
-dontwarn androidx.compose.**
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations, AnnotationDefault, Signature, InnerClasses, EnclosingMethod
-keepclassmembers class kotlin.Metadata { *; }
-dontwarn kotlin.**
-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation

# ---- App data models read/written through DataStore JSON ----
-keep class com.liquidplayer.app.data.** { *; }
-keep class com.liquidplayer.app.ui.player.PlayerUiState { *; }
-keep class com.liquidplayer.app.ui.player.PlaybackService { *; }
-keep class com.liquidplayer.app.ui.player.PlaybackEngineCoordinator { *; }
-keep class com.liquidplayer.app.ui.player.ResumeController { *; }
-keep class com.liquidplayer.app.ui.player.FrameCapture { *; }
-keep class com.liquidplayer.app.ui.player.SleepAndLoopController { *; }
-keep class com.liquidplayer.app.ui.player.SubtitleManager { *; }
-keep class com.liquidplayer.app.ui.player.PlayerWindowController { *; }
-keep class com.liquidplayer.app.data.PlaybackEntry { *; }
-keep class com.liquidplayer.app.data.VaultStore { *; }
# BiometricPrompt callbacks are invoked through reflection/binder from the library.
-keep class androidx.biometric.** { *; }
-dontwarn androidx.biometric.**
-keep class androidx.fragment.app.FragmentActivity { *; }

# ---- AndroidX DataStore / Lifecycle ----
-dontwarn androidx.datastore.**
-dontwarn androidx.lifecycle.**
-dontwarn org.json.**

# ---- Android components referenced only from the manifest ----
-keep class com.liquidplayer.app.MainActivity { *; }
-keep class com.liquidplayer.app.ui.player.PlayerActivity { *; }
-keep class com.liquidplayer.app.ui.player.PlaybackService { *; }
-keep class com.liquidplayer.app.LiquidApp { *; }
