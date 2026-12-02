# Keep Kotlin serialization generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class io.github.lviy.multica.data.**$$serializer { *; }
-keepclassmembers class io.github.lviy.multica.data.** {
    *** Companion;
}
-keepclasseswithmembers class io.github.lviy.multica.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}
