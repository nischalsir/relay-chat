# R8 rules for Relay's release build. R8 shrinks and optimises the app, which makes Compose screens much
# faster. These keep what native code or reflection looks up by name.

# Readable crash traces (map them back with build/outputs/mapping/release/mapping.txt).
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*
-renamesourcefileattribute SourceFile

# WebRTC: the native library calls back into these Java classes by name.
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**

# WebRTC's JNI layer (jni_zero) is looked up by name from native code too (org.jni_zero.JniZero and friends).
# Without these rules R8 renamed it, and every call crashed the app the moment WebRTC started (2.3.0 to 2.4.2).
-keep class org.jni_zero.** { *; }
-dontwarn org.jni_zero.**
-keepclasseswithmembers,includedescriptorclasses class * { @org.jni_zero.CalledByNative <methods>; }
-keepclasseswithmembers,includedescriptorclasses class * { @org.jni_zero.CalledByNativeUnchecked <methods>; }
-keepclasseswithmembers,includedescriptorclasses class * { @org.jni_zero.AccessedByNative <fields>; }
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }

# Signal's crypto library (end-to-end encryption) is native and looks its classes up by name.
-keep class org.signal.libsignal.** { *; }
-dontwarn org.signal.libsignal.**

# NewPipe extractor (music search) runs JavaScript through Rhino, which uses reflection.
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**

# Credential Manager finds its Play services provider by reflection.
-if class androidx.credentials.CredentialManager
-keep class androidx.credentials.playservices.** { *; }

# kotlinx.serialization: keep the app's generated serializers (Supabase reads and writes JSON with them).
-keepclassmembers class com.talkora.** {
    *** Companion;
}
-keepclasseswithmembers class com.talkora.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.talkora.**$$serializer { *; }

# Google Mobile Ads SDK (AdMob Native & Rewarded ads).
-keep class com.google.android.gms.ads.** { *; }
-dontwarn com.google.android.gms.ads.**

# Ktor and OkHttp optional dependencies that are not on Android.
-dontwarn org.slf4j.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn io.ktor.util.debug.**
-dontwarn java.lang.management.**
