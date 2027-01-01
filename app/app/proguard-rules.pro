# lpac is reached through a small jni shim, keep the declarations
-keep class com.talke.euicc.LpacNative { *; }
-keepclasseswithmembernames class * { native <methods>; }

# kotlinx.serialization keeps its own rules; these cover the sync models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class com.talke.sync.** {
    *** Companion;
}
-keepclasseswithmembers class com.talke.sync.** {
    kotlinx.serialization.KSerializer serializer(...);
}
