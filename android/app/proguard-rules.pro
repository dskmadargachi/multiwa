# MultiWA v1.60 R8 keep rules: shrink everything else, never break JNI,
# manifest entry points, WorkManager workers or the Node bridge.
-keep class com.therajesh.agent.** { *; }
-keep class com.example.messenger.MainActivity { *; }
-keepclasseswithmembernames class * { native <methods>; }
-keep class * extends android.app.Service { *; }
-keep class * extends android.content.BroadcastReceiver { *; }
-keep class * extends androidx.work.ListenableWorker { <init>(android.content.Context, androidx.work.WorkerParameters); }
-keep class androidx.work.impl.WorkDatabase { *; }
-dontwarn org.jetbrains.annotations.**
-dontwarn com.airbnb.lottie.**
