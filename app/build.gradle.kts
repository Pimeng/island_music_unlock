import java.io.ByteArrayInputStream
import java.security.KeyFactory
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) {
        f.inputStream().use { load(it) }
    }
}

fun propOrEnv(propKey: String, envKey: String): String? =
    localProps.getProperty(propKey)?.takeIf { it.isNotBlank() }
        ?: System.getenv(envKey)?.takeIf { it.isNotBlank() }

// Optional release signing via PKCS#8 (.pk8) + X.509 (.pem) configured in local.properties or env
val pk8Path = propOrEnv("signing.pk8", "SIGNING_PK8")
val certPath = propOrEnv("signing.cert", "SIGNING_CERT")
val pk8File = pk8Path?.let { rootProject.file(it) }
val certFile = certPath?.let { rootProject.file(it) }

val generatedP12File = layout.buildDirectory.file("signing/release_generated.p12").get().asFile
val generatedStorePass = "release_transient_store"
val generatedKeyAlias = "release_key"

if (pk8File != null && certFile != null && pk8File.exists() && certFile.exists()) {
    generatedP12File.parentFile.mkdirs()
    val needsRegen = !generatedP12File.exists() ||
        generatedP12File.lastModified() < pk8File.lastModified() ||
        generatedP12File.lastModified() < certFile.lastModified()
    if (needsRegen) {
        val privateKey = KeyFactory.getInstance("RSA")
            .generatePrivate(PKCS8EncodedKeySpec(pk8File.readBytes()))
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certFile.readBytes()))
        val ks = KeyStore.getInstance("PKCS12")
        ks.load(null, null)
        ks.setKeyEntry(generatedKeyAlias, privateKey, generatedStorePass.toCharArray(), arrayOf(cert))
        generatedP12File.outputStream().use { out ->
            ks.store(out, generatedStorePass.toCharArray())
        }
    }
}

// Optional standard JKS / PKCS12 keystore via local.properties or env
val jksPath = propOrEnv("signing.storeFile", "SIGNING_STORE_FILE")
val jksFile = jksPath?.let { rootProject.file(it) }

android {
    namespace = "io.github.pimeng.island.musicunlock"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.pimeng.island.musicunlock"
        minSdk = 29
        targetSdk = 35
        versionCode = 140
        versionName = "1.4.0"

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        if (generatedP12File.exists()) {
            create("release") {
                storeFile = generatedP12File
                storePassword = generatedStorePass
                keyAlias = generatedKeyAlias
                keyPassword = generatedStorePass
                storeType = "PKCS12"
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        } else if (jksFile != null && jksFile.exists()) {
            create("release") {
                storeFile = jksFile
                storePassword = propOrEnv("signing.storePassword", "SIGNING_STORE_PASSWORD")
                keyAlias = propOrEnv("signing.keyAlias", "SIGNING_KEY_ALIAS")
                keyPassword = propOrEnv("signing.keyPassword", "SIGNING_KEY_PASSWORD")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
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
            signingConfig = signingConfigs.findByName("release")
                ?: signingConfigs.getByName("debug")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

// Build small synthetic DEX fixtures with the SDK already used by this project.
val testBuildToolsVersion = android.buildToolsVersion
val testD8 = androidComponents.sdkComponents.sdkDirectory.map {
    it.file("build-tools/$testBuildToolsVersion/lib/d8.jar")
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("io.github.libxposed:api:102.0.0")
    testImplementation(files(testD8))

    compileOnly("io.github.libxposed:api:102.0.0")
    implementation("io.github.libxposed:service:102.0.0")

    implementation(platform("androidx.compose:compose-bom:2026.02.01"))
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    implementation("top.yukonga.miuix.kmp:miuix-ui-android:0.9.3")
}
