-keep class com.termux.terminal.NativeTerminal { *; }
-keep class com.termux.terminal.NativeStyling { *; }
-keep interface com.termux.terminal.NativeTerminal$WakeupCallback { *; }
-keepclassmembers class * implements com.termux.terminal.NativeTerminal$WakeupCallback {
    public void onNativeWakeup();
}
