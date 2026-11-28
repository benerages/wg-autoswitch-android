# R8-Regeln für WG-AutoSwitch
#
# Die Tunnel-Bibliothek ruft aus libwg-go.so per JNI zurück in Java (GoBackend,
# protect() des VpnService). Diese Klassen und nativen Methoden dürfen nicht
# umbenannt oder entfernt werden. Die Bibliothek bringt eigene consumer-Regeln mit;
# diese Zeilen sichern zusätzlich ab, bis der Spike (Meilenstein 1) das bestätigt.
-keep class com.wireguard.android.backend.GoBackend { *; }
-keep class com.wireguard.android.backend.GoBackend$* { *; }
-keepclasseswithmembernames class * { native <methods>; }

# Keine Debug-Ausgabe im Release-Build (Projektanweisung «Energie»)
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
