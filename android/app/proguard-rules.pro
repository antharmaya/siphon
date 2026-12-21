-keep class com.yausername.** { *; }
-dontwarn com.yausername.**
-keep class com.antharmaya.siphon.model.** { *; }
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.SerializationKt
-keep,includedescriptorclasses class com.antharmaya.siphon.model.**$$serializer { *; }
-keepclassmembers class com.antharmaya.siphon.model.** {
    *** Companion;
}
