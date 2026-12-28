import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}

val localRepositoryUrl = localProperties.getProperty("project.repository.url", "https://github.com/imzihuailin/ibudaoa").trim().removeSuffix("/").removeSuffix(".git")
require(localRepositoryUrl.isEmpty() || localRepositoryUrl.matches(Regex("https://github\\.com/[A-Za-z0-9][A-Za-z0-9_.-]{0,99}/[A-Za-z0-9][A-Za-z0-9_.-]{0,99}"))) {
    "project.repository.url must be a public HTTPS GitHub repository URL"
}

// The official Lite SDK is distributed as a ZIP rather than a Maven artifact.
val liteMapJar = layout.buildDirectory.file("sdk/amap-lite-1.3.2.jar")
val fetchLiteMapSdk by tasks.registering {
    outputs.file(liteMapJar)
    doLast {
        val url = URI("https://a.amap.com/lbs/static/amap_3dmap_lite/Lite3DMap.zip").toURL()
        val archive = url.openConnection().apply {
            connectTimeout = 15_000
            readTimeout = 30_000
        }.getInputStream().use { it.readBytes() }
        val checksum = MessageDigest.getInstance("SHA-256")
            .digest(archive).joinToString("") { "%02x".format(it) }
        check(checksum == "63e0a2e2c076b8920e5bec161a31d620e0209caf2a80e29b2786d1304912eec7") {
            "Unexpected AMap Lite SDK archive checksum"
        }
        ZipInputStream(archive.inputStream()).use { zip ->
            val jar = generateSequence { zip.nextEntry }.first {
                it.name == "Lite3DMap/Lite3DMap_1.3.2_AMapSearch_9.7.4_AMapLocation_6.4.9_20250521.jar"
            }
            check(!jar.isDirectory)
            val output = liteMapJar.get().asFile
            output.parentFile.mkdirs()
            output.outputStream().use { zip.copyTo(it) }
        }
    }
}

android {
    namespace = "io.github.ibudaoa"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.ibudaoa"
        minSdk = 29
        targetSdk = 36
        versionCode = 107
        versionName = "1.0.9"
        buildConfigField("String", "REPOSITORY_URL", "\"$localRepositoryUrl\"")
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions { jvmTarget = "17" }

    // Optional local signing identity survives cleanup of the temporary SDK/toolchain.
    // The file name is historical: this is the project-owned key for the only shipped build.
    val localSigningKey = rootProject.file(".local/signing/debug.keystore")
    if (localSigningKey.isFile) signingConfigs.getByName("debug").storeFile = localSigningKey

    packaging.resources {
        excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        excludes += "org/bouncycastle/pqc/crypto/picnic/*.properties"
        excludes += "META-INF/INDEX.LIST" // Desktop JAR lookup indexes are not used by Android.
        merges += "META-INF/io.netty.versions.properties"
    }

    buildTypes {
        release {
            // Single maintained build. First self-use release preserves the existing project-owned private signing identity.
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}

// Only one product variant: the self-use release. Developer tools live behind the in-app diagnostic switch.
androidComponents {
    beforeVariants { variantBuilder ->
        if (variantBuilder.buildType == "debug") variantBuilder.enable = false
    }
}

dependencies {
    implementation(files(liteMapJar).builtBy(fetchLiteMapSdk))
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.netty.http)
    implementation(libs.netty.handler)
    implementation(libs.bouncycastle.provider)
    testImplementation(libs.junit)
}

// Never silently generate another signing identity for a release.
tasks.matching { it.name == "validateSigningRelease" }.configureEach {
    doFirst {
        check(rootProject.file(".local/signing/debug.keystore").isFile) { "Fixed project signing key is required for a compatible release" }
    }
}
