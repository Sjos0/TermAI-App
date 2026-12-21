# Preserve OkHttp warnings/optional annotations
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# AndroidViewModelFactory instantiates AndroidViewModel subclasses through
# their public Application constructor. Keep the exact reflective entry point
# and class identity so R8's final mapping can prove the constructor remains.
-keep class com.example.viewmodel.TermAiViewModel {
    public <init>(android.app.Application);
}

# Keep the same constructor contract for any other AndroidViewModel subclass.
-keepclassmembers class * extends androidx.lifecycle.AndroidViewModel {
    public <init>(android.app.Application);
}

# Strip verbose android.util.Log calls in release builds for security & size
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
    public static int i(...);
}
