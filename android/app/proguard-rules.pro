# Keep youtubedl-android and its reflective extraction / JSON dependencies intact under R8.
-keep class com.yausername.** { *; }
-dontwarn com.yausername.**
-keep class org.apache.commons.compress.** { *; }
-dontwarn org.apache.commons.compress.**
-keep class org.apache.commons.io.** { *; }
-dontwarn org.apache.commons.io.**
-keep class com.fasterxml.jackson.** { *; }
-dontwarn com.fasterxml.jackson.**

# Keep Kotlinx serialization models and generated serializers.
-keep class com.antharmaya.siphon.model.** { *; }
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions, SourceFile, LineNumberTable
-dontnote kotlinx.serialization.SerializationKt
-keep,includedescriptorclasses class com.antharmaya.siphon.model.**$$serializer { *; }
-keepclassmembers class com.antharmaya.siphon.model.** {
    *** Companion;
}
