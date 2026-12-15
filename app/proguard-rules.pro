# Keep kotlinx.serialization generated serializers for network DTOs.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.aidaily.core.network.**$$serializer { *; }
-keep,includedescriptorclasses class com.aidaily.core.network.**$Companion { *; }
