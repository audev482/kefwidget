# Keep kotlinx.serialization and KEF client models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.kef.lsxii.**$$serializer { *; }
-keepclassmembers class com.kef.lsxii.** {
    *** Companion;
}
-keepclasseswithmembers class com.kef.lsxii.** {
    kotlinx.serialization.KSerializer serializer(...);
}
