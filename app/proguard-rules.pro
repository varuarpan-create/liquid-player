# ---- Media3 / ExoPlayer ----
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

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
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations, AnnotationDefault
-keepclassmembers class kotlin.Metadata { *; }
-dontwarn kotlin.**
-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation

# ---- App data models read/written through DataStore JSON ----
-keep class com.liquidplayer.app.data.** { *; }
-keep class com.liquidplayer.app.ui.player.PlayerUiState { *; }

# ---- AndroidX DataStore / Lifecycle ----
-dontwarn androidx.datastore.**
-dontwarn androidx.lifecycle.**
