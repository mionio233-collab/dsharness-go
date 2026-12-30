-keepattributes *Annotation*
-keep class kotlinx.serialization.** { *; }
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
# llama-jni.cpp looks up onToken(String)Z by name via JNI.
-keep interface io.github.hakunm.deepseekharness.local.LlamaCppBridge$TokenCallback { *; }
-keepclassmembers class * implements io.github.hakunm.deepseekharness.local.LlamaCppBridge$TokenCallback {
    boolean onToken(java.lang.String);
}

# Optional errorprone annotations referenced by dependencies; safe to strip.
-dontwarn com.google.errorprone.annotations.**

# WorkManager uses Room at runtime; its generated database implementation is created by reflection.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep class androidx.work.impl.WorkDatabase_Impl { *; }
-keepclassmembers class * extends androidx.room.RoomDatabase { <init>(); }

# sherpa-onnx JNI classes and callbacks
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep class io.github.hakunm.deepseekharness.voice.OnDeviceNeuralTtsEngine$TtsCancelCallback { *; }
-dontwarn com.k2fsa.sherpa.onnx.**
