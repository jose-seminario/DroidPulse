# Shizuku API & Provider
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**

# Shizuku UserService (instantiated via reflection in uid=2000 process)
-keep class com.droidpulse.mobile.ShellService {
    public <init>();
    *;
}
-keep interface com.droidpulse.mobile.IShellService { *; }
-keep class com.droidpulse.mobile.IShellService$Stub { *; }
-keep class com.droidpulse.mobile.IShellService$Stub$Proxy { *; }
-keep class com.droidpulse.mobile.IShellService$Default { *; }

# Keep AndroidX / Material reflective constructors safely
-keepclassmembers class * extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
}
