import java.io.File
import java.security.KeyStore
import java.security.PrivateKey
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// ---------------------------------------------------------------------------
// Version + auto-updater configuration (fed by gradle.properties / CI)
// ---------------------------------------------------------------------------
val versionProps = Properties().apply {
    val f = rootProject.file("gradle.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val appVersionName: String = (versionProps.getProperty("VERSION_NAME") ?: "1.0.0")
val appVersionCode: Int = (versionProps.getProperty("VERSION_CODE") ?: "1").toInt()
val githubRepo: String = (versionProps.getProperty("GITHUB_REPO") ?: "azmifatahi/Azmifkbm")

// ---------------------------------------------------------------------------
// Signing: environment overrides (CI secrets) fall back to the committed
// keystore so that every release keeps the SAME signature — required for the
// in-app auto-updater to install updates over an existing installation.
//
// The committed store is PKCS#12 (release.p12). On first build we convert it
// to a JKS copy with plain Java KeyStore APIs — no keytool needed — because
// AGP is guaranteed to read JKS.
// ---------------------------------------------------------------------------
val envKeystorePath = System.getenv("KEYSTORE_FILE")
val signingStorePassword: String = System.getenv("KEYSTORE_PASSWORD") ?: "hidbridge"
val signingKeyAlias: String = System.getenv("KEY_ALIAS") ?: "release"
val signingKeyPassword: String = System.getenv("KEY_PASSWORD") ?: "hidbridge"

fun ensureJksKeystore(): File {
    val p12 = rootProject.file("keystore/release.p12")
    val jks = rootProject.file("keystore/release.jks")
    if (!p12.exists()) return jks.takeIf { it.exists() } ?: p12
    if (!jks.exists() || jks.lastModified() < p12.lastModified()) {
        try {
            val src = KeyStore.getInstance("PKCS12")
            p12.inputStream().use { src.load(it, signingStorePassword.toCharArray()) }
            val dst = KeyStore.getInstance("JKS")
            dst.load(null, signingStorePassword.toCharArray())
            val alias = src.aliases().toList().firstOrNull() ?: signingKeyAlias
            val key = src.getKey(alias, signingStorePassword.toCharArray()) as? PrivateKey
            val chain = src.getCertificateChain(alias)
            if (key != null && chain != null) {
                // Classic JKS API — avoids PrivateKeyEntry overload headaches.
                dst.setKeyEntry(alias, key, signingKeyPassword.toCharArray(), chain)
                jks.parentFile?.mkdirs()
                jks.outputStream().use { dst.store(it, signingStorePassword.toCharArray()) }
                println("Signing: converted keystore/release.p12 -> release.jks")
            }
        } catch (e: Exception) {
            println("Signing: keystore conversion failed (${e.message}) — falling back to p12")
        }
    }
    return if (jks.exists()) jks else p12
}

val signingStoreFile: String = envKeystorePath?.takeIf { it.isNotBlank() }
    ?: ensureJksKeystore().absolutePath

android {
    namespace = "com.hidbridge.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.hidbridge.app"
        minSdk = 29
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName

        buildConfigField("String", "GITHUB_REPO", "\"$githubRepo\"")
        buildConfigField("String", "VERSION_NAME", "\"$appVersionName\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            val f = File(signingStoreFile)
            storeFile = if (f.isAbsolute) f else rootProject.file(signingStoreFile)
            storePassword = signingStorePassword
            keyAlias = signingKeyAlias
            keyPassword = signingKeyPassword
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // BouncyCastle ships the same OSGi manifest from every multi-release
        // JAR — mergeDebugJavaResource dies without this.
        resources.excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        resources.excludes += "**/module-info.class"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.navigation.compose)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.websockets)

    implementation(libs.bouncycastle.bcpkix)

    testImplementation(libs.junit)
}
