# Keep kotlinx.serialization generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class com.hidbridge.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.hidbridge.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Ktor (CIO server)
-dontwarn io.ktor.**
-keep class io.ktor.** { *; }
# slf4j-api comes with Ktor but Android has no JVM binding — the impl classes
# (org.slf4j.impl.*) are intentionally absent and the calls no-op.
-dontwarn org.slf4j.**
-dontwarn org.slf4j.impl.**
-keep class org.slf4j.** { *; }

# BouncyCastle
-dontwarn org.bouncycastle.**
-keep class org.bouncycastle.** { *; }

# App model classes used via reflection by Room/serialization
-keep class com.hidbridge.app.data.** { *; }
