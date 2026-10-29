# R8 rules for the release build.

# Tandem's sign-in page calls these by name from JavaScript.
-keepclassmembers class com.pumpdash.app.ui.TypedSignIn {
    @android.webkit.JavascriptInterface <methods>;
}

# Ktor checks for a desktop debugger with a class Android doesn't have.
-dontwarn java.lang.management.**

# Line numbers in Play Console crash reports. The bundle carries the mapping
# file, so Play turns the short names back into real ones.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
