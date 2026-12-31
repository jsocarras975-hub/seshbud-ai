# SeshBud AI release shrinking rules.
# Compose, OkHttp, and coroutines ship consumer rules; keep the app entry
# point and JSON-based API surface explicit.
-keep class com.seshbud.ai.MainActivity { *; }
-keepattributes SourceFile,LineNumberTable
-dontwarn org.json.**

# 2.8.0 chunk 3: Glance widget receivers, QS tiles, Wear listener.
# Manifest-declared components are kept by aapt rules, but Glance
# instantiates the widget classes reflectively through the receiver.
-keep class com.seshbud.ai.QuickLogWidgetProvider { *; }
-keep class com.seshbud.ai.SeshStatusWidgetProvider { *; }
-keep class com.seshbud.ai.GroundMeWidgetProvider { *; }
-keep class com.seshbud.ai.StashBurpWidgetProvider { *; }
-keep class com.seshbud.ai.QuickLogWidget { *; }
-keep class com.seshbud.ai.SeshStatusWidget { *; }
-keep class com.seshbud.ai.GroundMeWidget { *; }
-keep class com.seshbud.ai.StashBurpWidget { *; }
-keep class com.seshbud.ai.SeshTileService { *; }
-keep class com.seshbud.ai.GroundMeTileService { *; }
-keep class com.seshbud.ai.WearListenerService { *; }
-keep class androidx.glance.** { *; }
-dontwarn androidx.glance.**
-dontwarn com.google.android.gms.wearable.**
