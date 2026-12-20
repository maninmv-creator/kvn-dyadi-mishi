plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

if (providers.gradleProperty("withBenchmarks").isPresent) {
    apply(plugin = "androidx.baselineprofile")
    dependencies { add("baselineProfile", project(":baselineprofile")) }
}

fun prop(name: String) = providers.gradleProperty(name).get()
fun escaped(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

val rustCoreVersion = "0.12.0"

android {
    namespace = "app.vpn.client"
    compileSdk = 36

    defaultConfig {
        applicationId = prop("APP_ID")
        minSdk = 26
        targetSdk = 36
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        versionCode = prop("VERSION_CODE").toInt()
        versionName = prop("VERSION_NAME")
        resValue("string", "app_name", prop("APP_NAME"))
        buildConfigField("String", "CONFIG_URL", escaped(prop("CONFIG_URL")))
        buildConfigField("String", "SUBSCRIPTION_USER_AGENT", escaped(prop("SUBSCRIPTION_USER_AGENT")))
        buildConfigField("String", "RUST_CORE_VERSION", escaped(rustCoreVersion))
    }

    signingConfigs {
        create("release") {
            val path = System.getenv("KEYSTORE_PATH")
            if (!path.isNullOrBlank()) {
                storeFile = file(path)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (!System.getenv("KEYSTORE_PATH").isNullOrBlank()) signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        jniLibs { useLegacyPackaging = true }
    }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/defaultAssets"))
}

val copyDefaultConfig by tasks.registering(Copy::class) {
    from(rootProject.file("../shared/default-config.json"))
    from("libs/core-version.txt")
    into(layout.buildDirectory.dir("generated/defaultAssets"))
}
tasks.named("preBuild") { dependsOn(copyDefaultConfig) }

dependencies {
    implementation(project(":core"))
    implementation(files("libs/libv2ray.aar"))
    implementation("io.github.aimalygin:xray-rust-mobile:$rustCoreVersion")

    implementation(platform("androidx.compose:compose-bom:2025.07.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.work:work-runtime-ktx:2.10.2")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")
}
