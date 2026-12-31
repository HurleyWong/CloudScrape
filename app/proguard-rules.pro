# Retain clean stack traces for diagnostics
-keepattributes SourceFile,LineNumberTable
-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,AnnotationDefault

# Compact obfuscated package hierarchy for smaller DEX string tables
-repackageclasses 'o'

# Strip debug/verbose logging in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Application & Entrypoint
-keep class com.cloudscrape.app.CloudScrapeApp { *; }
-keep class com.cloudscrape.app.MainActivity { *; }

# WorkManager workers instantiated via reflection
-keep class com.cloudscrape.app.work.LibraryWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.cloudscrape.app.update.UpdateWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Room Database & generated implementations instantiated reflectively
-keep class com.cloudscrape.app.data.LibraryDatabase { *; }
-keep class com.cloudscrape.app.data.LibraryDatabase_Impl { *; }
-keep class com.cloudscrape.app.data.LibraryDatabase_AutoMigration_* { *; }

# Retrofit API interfaces
-keep interface com.cloudscrape.app.data.TmdbService { *; }
-keep interface com.cloudscrape.app.data.Posters { *; }
-keep interface com.cloudscrape.app.data.ChatApi { *; }
-keep interface com.cloudscrape.app.data.AliApi { *; }

# kotlinx.serialization models, Companion & generated serializers
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.cloudscrape.app.**$$serializer { *; }
-keepclassmembers class com.cloudscrape.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.cloudscrape.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class com.cloudscrape.app.** { *; }

# Keep enums used in Room/Serialization/UI state
-keepclassmembers enum com.cloudscrape.app.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Suppress benign warnings from optional JVM/reflection stubs in OkHttp/Okio/Retrofit/Tink
-dontwarn okio.**
-dontwarn okhttp3.**
-dontwarn retrofit2.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**
-dontwarn javax.annotation.**
-dontwarn com.google.errorprone.**
-dontwarn java.lang.invoke.StringConcatFactory
