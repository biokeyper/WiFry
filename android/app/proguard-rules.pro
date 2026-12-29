# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in /usr/local/Cellar/android-sdk/24.3.3/tools/proguard/proguard-android.txt
# You can edit the include path and order by changing the proguardFiles
# directive in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# ─── WiFry Keep Rules ──────────────────────────────────────────────────────────

# Background services and BroadcastReceivers must not be renamed
-keep class com.wifry.firewall.LocalFirewallService { *; }
-keep class com.wifry.alarm.NetworkWatcherService { *; }
-keep class com.wifry.alarm.AlarmDismissActivity { *; }
-keep class com.wifry.boot.BootReceiver { *; }
-keep class com.wifry.focus.FocusProfileReceiver { *; }
-keep class com.wifry.focus.FocusProfileModule { *; }

# React Native native module getName() must be preserved
-keepclassmembers class * extends com.facebook.react.bridge.ReactContextBaseJavaModule {
    public java.lang.String getName();
}

# React Native @ReactMethod annotated methods must survive
-keepclassmembers class * {
    @com.facebook.react.bridge.ReactMethod <methods>;
}

# The app's own native layer is tiny; keeping it whole costs nothing and removes any risk
# of R8 stripping bridge modules, event payload builders, or service entry points.
-keep class com.wifry.** { *; }

# Keep line numbers so Play's deobfuscated stack traces point at real source lines
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
