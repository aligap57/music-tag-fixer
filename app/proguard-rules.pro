# Music Tag Fixer release rules. Keep tag parsing, Media3, and the app itself.
-keep class ir.musictag.** { *; }
-keep class org.jaudiotagger.** { *; }
-dontwarn org.jaudiotagger.**
-keep class androidx.media3.** { *; }
-keepattributes *Annotation*,InnerClasses,Signature,EnclosingMethod
# Compose / Kotlin
-keep class kotlin.Metadata { *; }
-dontwarn kotlinx.atomicfu.**
