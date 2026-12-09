# R8 rules for ClearMovie.
#
# Hilt, Room, DataStore, Compose and AppCompat ship consumer rules inside their
# artifacts, so nothing app-specific is needed yet.

# Keep source file + line numbers so stack traces from users stay readable.
# The app is open source: obfuscation is not a goal, size is.
-keepattributes SourceFile,LineNumberTable
-dontobfuscate

# cm-voice-choice: the voice pack's native libraries call back into these classes and read their
# fields by name (sherpa-onnx JNI), or reach them by reflection (Vosk through JNA).
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-dontwarn java.awt.**

# cm-voice-pack-download: the voice pack downloader is the only code that may use the network. It is
# kept whole (not inlined or merged into other classes), so scripts/verify-release-apks.sh can check
# that every network call in the release APK is in this class or a known, unused library one.
-keep class com.itsluminous.clearmovie.data.voice.PackDownloader { *; }
# cm-voice-gemini: the Gemini voices client is the only other code that may use the network, and only
# to reach the Gemini API's host; kept whole for the same check.
-keep class com.itsluminous.clearmovie.data.voice.GeminiSpeech { *; }
# cm-tut-in-app-help: the help screen's web view opens only the help's pages on GitHub Pages; the
# browser that calls it and the one class naming the help's address are kept whole for the same check.
-keep class com.itsluminous.clearmovie.ui.help.HelpBrowser { *; }
-keep class com.itsluminous.clearmovie.ui.help.HelpPages { *; }

# Android 10 and 11 have no android.media.metrics.LogSessionId (API 31). Media3 keeps one in a few fields, always
# null there. Merged into another class by R8 (AGP 9.1.1), such a field became an Object read back through a cast
# to LogSessionId, and that cast fails on Android 10 even for null: saving a video crashed with NoClassDefFoundError
# (cm-release-014). A class that has such a field is kept as it is, so it is never merged; it may still be removed
# when unused. Check this again when AGP or Media3 changes.
-keepclasseswithmembers,allowshrinking class * {
    android.media.metrics.LogSessionId *;
}
