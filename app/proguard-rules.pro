# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# Keeps top-level and nested classes directly in com.sun.jna (skips subpackages)
-keep class com.sun.jna.* { *; }
-keepclassmembers class * extends com.sun.jna.Structure {
    <fields>;
}
-keepclassmembers class * implements com.sun.jna.Library {
    public <methods>;
}
-keepclassmembers class * implements com.sun.jna.Callback {
    public <methods>;
}
-dontwarn com.sun.jna.**

# Keep Vosk JNI bindings
-keep class org.vosk.** { *; }
