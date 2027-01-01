# Release shrinking rules. Most libraries ship their own consumer rules; these are belt-and-braces.

# Media3 (ExoPlayer / PlayerView): components are created reflectively in places.
-keep class androidx.media3.exoplayer.** { *; }
-keep class androidx.media3.ui.** { *; }
-keep class androidx.media3.common.** { *; }
-keep class androidx.media3.decoder.** { *; }
-dontwarn androidx.media3.**

# PlayerView is inflated from res/layout/view_player_surface.xml (surface_view).
-keep class androidx.media3.ui.PlayerView { *; }

# Coil 3 (and its video frame decoder, which uses MediaMetadataRetriever).
-keep class coil3.** { *; }
-dontwarn coil3.**
-dontwarn okio.**
-dontwarn okhttp3.**

# DataStore Preferences.
-keep class androidx.datastore.** { *; }
-dontwarn androidx.datastore.**

# Coroutines.
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-dontwarn kotlinx.coroutines.**

# Keep line numbers in crash reports.
-keepattributes SourceFile,LineNumberTable

# Media3 session: the background-playback service and its notification machinery.
-keep class androidx.media3.session.** { *; }
-keep class com.localreels.app.playback.PlaybackService { *; }
