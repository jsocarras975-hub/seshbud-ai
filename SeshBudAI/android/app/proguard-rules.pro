# SeshBud AI release shrinking rules.
# Compose, OkHttp, and coroutines ship consumer rules; keep the app entry
# point and JSON-based API surface explicit.
-keep class com.seshbud.ai.MainActivity { *; }
-keepattributes SourceFile,LineNumberTable
-dontwarn org.json.**
