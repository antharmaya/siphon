# Keep Kotlinx serialization models and generated serializers.
-keep class com.antharmaya.siphon.model.** { *; }
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions, SourceFile, LineNumberTable
-dontnote kotlinx.serialization.SerializationKt
-keep,includedescriptorclasses class com.antharmaya.siphon.model.**$$serializer { *; }
-keepclassmembers class com.antharmaya.siphon.model.** {
    *** Companion;
}

# libtorrent calls back into these by name.
-keep class org.libtorrent4j.swig.** { *; }

# Printing a kept page answers the print adapter from inside its own package (see android/print/PrintCalls.kt).
-keep class android.print.PrintCalls** { *; }
