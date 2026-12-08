# JNI entry points
-keep class app.ember.browser.adblock.AdblockNative { native <methods>; }
# JavaScript bridge methods
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
