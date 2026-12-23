# CallPierce ProGuard / R8 Rules

# Keep Kotlinx Serialization generated serializers & annotated classes
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class io.github.haseebicious.callpierce.model.**$$serializer { *; }
-keepclassmembers class io.github.haseebicious.callpierce.model.** {
    *** Companion;
}
-keepclasseswithmembers class io.github.haseebicious.callpierce.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class io.github.haseebicious.callpierce.provisioning.**$$serializer { *; }
-keepclassmembers class io.github.haseebicious.callpierce.provisioning.** {
    *** Companion;
}
-keepclasseswithmembers class io.github.haseebicious.callpierce.provisioning.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Shizuku API, Provider, and CallPierce Shizuku UserService + AIDL
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.server.** { *; }
-keep class io.github.haseebicious.callpierce.shizuku.IShizukuDndService { *; }
-keep class io.github.haseebicious.callpierce.shizuku.IShizukuDndService$* { *; }
-keep class io.github.haseebicious.callpierce.shizuku.ShizukuDndUserService { *; }

# Keep ZXing core classes used for QR encode/decode
-keep class com.google.zxing.** { *; }

# Keep Android components & Room if added later
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class io.github.haseebicious.callpierce.detection.** { *; }
-keep class io.github.haseebicious.callpierce.siren.** { *; }
-keep class io.github.haseebicious.callpierce.schedule.** { *; }

# Keep Parcelables & Enums
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
