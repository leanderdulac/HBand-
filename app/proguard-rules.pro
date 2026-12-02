# R8 rules for Next2U Paciente (release is minified since 1.8.6).
# Rule of thumb: when unsure whether something is reached by reflection / JNI /
# a persisted class name, keep it. Do NOT relax these without a device test.

# ---- Stack traces (Play Console deobfuscation uses mapping.txt) -----------------
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keepattributes Signature,InnerClasses,EnclosingMethod,Exceptions,*Annotation*,RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,AnnotationDefault

# ---- Vendor watch SDK (Veepoo/HBand + Jieli + Bluetrum + Nordic) -------------------
# Entire SDK stays untouched: it uses Gson/reflection on its models, static JNI
# registration (names are baked into the .so files) and callback interfaces.
-keep class com.veepoo.** { *; }
-keep interface com.veepoo.** { *; }
-keep enum com.veepoo.** { *; }
-keep class com.vp.** { *; }
-keep class vip.inode.** { *; }
-keep class vpno.nordicsemi.** { *; }
-keep class com.inuker.** { *; }
-keep class com.jieli.** { *; }
-keep interface com.jieli.** { *; }
-keep class com.bluetrum.** { *; }
-keep class no.nordicsemi.** { *; }
-keep class io.runtime.mcumgr.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-dontwarn com.veepoo.**
-dontwarn com.vp.**
-dontwarn vip.inode.**
-dontwarn vpno.nordicsemi.**
-dontwarn com.inuker.**
-dontwarn com.jieli.**
-dontwarn com.bluetrum.**
-dontwarn no.nordicsemi.**
-dontwarn io.runtime.mcumgr.**
-dontwarn com.fasterxml.jackson.**
-dontwarn org.slf4j.**

# Any class with native methods keeps its name and those methods (JNI lookup by name).
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
# SQLCipher native code calls back into these Java classes.
-keep class net.zetetic.database.** { *; }
-dontwarn net.zetetic.**

# ---- Components created by the system from their class name ------------------------
# (the manifest components are also kept by AAPT; WorkManager persists worker class
# names across app updates, so their names must not change.)
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.example.HBandHealthSyncApp { *; }
-keep class com.example.data.hband.HBandBleService { *; }
-keep class com.example.data.hband.HBandBootReceiver { *; }
-keep class com.example.data.hband.HBandWatchdogReceiver { *; }

# ---- Room (generated *_Impl found by name; entities/DAOs kept as a precaution) ------
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }

# ---- Retrofit / OkHttp / Moshi (network models and service) -------------------------
-keep interface com.example.data.remote.HealthTechApiService { *; }
-keepclassmembers,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-keep class kotlin.coroutines.Continuation
-keep,allowobfuscation,allowshrinking class retrofit2.Response
# Moshi-generated adapters (found with Class.forName(<model>JsonAdapter)).
-keep @com.squareup.moshi.JsonClass class * { *; }
-keep class **JsonAdapter { *; }
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.*
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ---- Reflection used by the app itself ----------------------------------------------
# BluetoothDevice.removeBond() is a framework class (never obfuscated); nothing else
# in com.example is looked up by name.
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ---- Firebase / Gemini (Firebase AI Logic) and Google libs ship consumer rules. ------
# Gemini API key stays in BuildConfig (string constants are never removed by R8).
-keep class com.example.BuildConfig { *; }
-dontwarn com.google.firebase.**
