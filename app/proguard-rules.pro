# Add project specific ProGuard rules here.
# NanoHTTPD
-keep class fi.iki.elonen.** { *; }
# OkHttp
-dontwarn okhttp3.**
-keep class okhttp3.** { *; }
# Gson
-keep class com.google.gson.** { *; }
-keepattributes Signature
-keepattributes *Annotation*

# Giữ các method @JavascriptInterface (WebView bridge gọi từ JS)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface

# Giữ các model dùng qua Gson / JSON
-keep class com.yourname.remotecontrol.model.** { *; }
-keepclassmembers class com.yourname.remotecontrol.service.RemoteCommand** { *; }
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.**