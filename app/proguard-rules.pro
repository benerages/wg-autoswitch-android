# R8 rules for WG-AutoSwitch
#
# libwg-go.so calls back into Java via JNI (GoBackend, protect() of the VpnService).
# These classes and native methods must not be renamed or removed. The library ships
# its own consumer rules; these lines are an extra safeguard until the spike
# (milestone 1) confirms them.
-keep class com.wireguard.android.backend.GoBackend { *; }
-keep class com.wireguard.android.backend.GoBackend$* { *; }
-keepclasseswithmembernames class * { native <methods>; }

# No debug output in release builds (project brief, section Energy)
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
