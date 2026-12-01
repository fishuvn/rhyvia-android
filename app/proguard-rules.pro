# Keep kotlinx.serialization serializers & models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class app.rhyvia.android.**$$serializer { *; }
-keepclassmembers class app.rhyvia.android.** { *** Companion; }

# Keep MapLibre Native JNI bridge classes
-keep class org.maplibre.android.** { *; }
-dontwarn org.maplibre.android.**
