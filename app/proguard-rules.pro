# App code is kept as-is (Shizuku user service, JNI, patcher resources are loaded by name).
-keep class dev.kaos.kaosgfx.** { *; }
-keep class rikka.shizuku.** { *; }
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-ignorewarnings
