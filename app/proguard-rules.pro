# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in android-sdk/tools/proguard/proguard-android.txt
# You can edit the include path and order by changing the proguardFiles
# directive in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

-dontobfuscate
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# Keep @Keep annotated classes and members
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# Keep all JNI native methods across Termux packages
-keepclasseswithmembernames,includedescriptorclasses class com.termux.** {
    native <methods>;
}

# Rust JNI bridges & PTY wakeup callback (invoked from native thread via GetMethodID)
-keep class com.termux.terminal.NativeTerminal { *; }
-keep interface com.termux.terminal.NativeTerminal$WakeupCallback { *; }
-keep class * implements com.termux.terminal.NativeTerminal$WakeupCallback {
    public void onNativeWakeup();
}
-keep class com.termux.terminal.NativeStyling { *; }

# C++ JNI bridges (libtermux-bootstrap.so & liblocal-socket.so)
-keep class com.termux.app.TermuxInstaller {
    public static native byte[] getZip();
}
-keep class com.termux.shared.jni.models.JniResult { *; }
-keep class com.termux.shared.net.socket.local.PeerCred { *; }
-keep class com.termux.shared.net.socket.local.LocalSocketManager { *; }

# Serializable models passed via Intent / disk cache (ReportActivity, RunCommand, etc.)
-keepnames class com.termux.** implements java.io.Serializable
-keepclassmembers class com.termux.** implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

# HiddenApiBypass & optional transitive warnings
-keep class org.lsposed.hiddenapibypass.** { *; }
-dontwarn org.lsposed.hiddenapibypass.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.checkerframework.**
