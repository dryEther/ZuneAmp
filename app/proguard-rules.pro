# Preserve annotations required by Room, WebView @JavascriptInterface, and reflection
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Preserve WebView JavaScript bridge methods (YouTube IFrame player bridge)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Preserve Room Database, Entities, and DAOs for R8
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }

# Preserve data models, Room entities, and WorkManager workers
-keep class com.example.model.** { *; }
-keep class com.example.data.local.** { *; }
-keepclassmembers class com.example.model.** { *; }
-keepclassmembers class com.example.data.local.** { *; }
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Preserve Android MediaService, ContentProvider & BroadcastReceiver components
-keep class com.example.data.player.ZuneMediaSessionService { *; }
-keep class com.example.data.player.MediaNotificationActionReceiver { *; }
-keep class com.example.data.player.MediaArtworkProxyProvider { *; }
-keep class com.example.data.player.MediaBrowserCallerValidator { *; }
-keep class com.example.data.player.AndroidAutoBrowseTree { *; }
-keep class com.example.data.player.SystemMediaSessionController { *; }

# Suppress harmless optional platform warnings from OkHttp / Conscrypt
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Preserve Android X509TrustManagerExtensions reflective 3-arg checkServerTrusted(chain, authType, host)
-keep class com.example.data.remote.ScopedPlexTlsConfig$ScopedPlexTrustManager {
    public java.util.List checkServerTrusted(java.security.cert.X509Certificate[], java.lang.String, java.lang.String);
}
