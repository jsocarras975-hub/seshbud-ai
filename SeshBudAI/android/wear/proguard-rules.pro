# Wear companion: manifest components + complication service.
-keep class com.seshbud.ai.wear.MainActivity { *; }
-keep class com.seshbud.ai.wear.WearSyncListenerService { *; }
-keep class com.seshbud.ai.wear.SeshComplicationService { *; }
-keepattributes SourceFile,LineNumberTable
-dontwarn com.google.android.gms.wearable.**
-dontwarn androidx.wear.watchface.**
