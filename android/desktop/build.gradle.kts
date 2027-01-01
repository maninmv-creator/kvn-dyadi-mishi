import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose") version "1.8.2"
}

fun prop(name: String) = providers.gradleProperty(name).get()
fun escaped(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$") + "\""

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

// Работа с ботами и экраны кабинета общие с Android: файлы берутся оттуда при сборке.
val sharedSources by tasks.registering(Sync::class) {
    from("../app/src/main/java") {
        include(
            "app/vpn/client/data/CompatibleResponse.kt",
            "app/vpn/client/data/CabinetBackend.kt",
            "app/vpn/client/data/BedolagaBackend.kt",
            "app/vpn/client/data/StealthnetBackend.kt",
            "app/vpn/client/data/RwBackend.kt",
            "app/vpn/client/data/NetworkRestrictions.kt",
            "app/vpn/client/data/Cabinet.kt",
            "app/vpn/client/data/PostsClient.kt",
            "app/vpn/client/data/TvTransferClient.kt",
            "app/vpn/client/ui/BrandComponents.kt",
            "app/vpn/client/ui/RwAppearance.kt",
            "app/vpn/client/ui/NetworkRestrictionBadge.kt",
            "app/vpn/client/ui/NewsScreen.kt",
            "app/vpn/client/ui/DevicesSection.kt",
            "app/vpn/client/ui/AboutScreen.kt",
            "app/vpn/client/ui/CabinetScreen.kt",
            "app/vpn/client/ui/NativeAccountScreens.kt",
            "app/vpn/client/ui/RwMiniProfile.kt",
            "app/vpn/client/ui/LoginScreen.kt",
            "app/vpn/client/ui/SupportScreen.kt",
            "app/vpn/client/ui/HomeSpace.kt",
            "app/vpn/client/ui/ManualSetupCard.kt",
            "app/vpn/client/ui/TvTransferScreen.kt",
            "app/vpn/client/ui/UpdatesScreen.kt",
        )
    }
    into(layout.buildDirectory.dir("generated/shared"))
}

val buildInfo by tasks.registering {
    val file = layout.buildDirectory.file("generated/info/app/vpn/client/BuildInfo.kt")
    val configUrl = prop("CONFIG_URL")
    // The displayed brand comes from RemoteConfig. Keep native identity ASCII on Windows.
    val appName = "KVN by Uncle Misha"
    val userAgent = prop("SUBSCRIPTION_USER_AGENT")
    val versionCode = prop("VERSION_CODE")
    val versionName = prop("VERSION_NAME")
    inputs.property("values", listOf(configUrl, appName, userAgent, versionCode, versionName))
    outputs.file(file)
    doLast {
        file.get().asFile.apply {
            parentFile.mkdirs()
            writeText(
                "package app.vpn.client\n\nobject BuildInfo {\n" +
                    "    const val CONFIG_URL = ${escaped(configUrl)}\n" +
                    "    const val APP_NAME = ${escaped(appName)}\n" +
                    "    const val SUBSCRIPTION_USER_AGENT = ${escaped(userAgent)}\n" +
                    "    const val VERSION_CODE = ${versionCode}L\n" +
                    "    const val VERSION_NAME = ${escaped(versionName)}\n}\n",
            )
        }
    }
}

val defaultConfig by tasks.registering(Copy::class) {
    from(rootProject.file("../shared/default-config.json"))
    from(rootProject.file("app/src/main/assets/cabinet_bridge.js"))
    into(layout.buildDirectory.dir("generated/res"))
}

sourceSets["main"].resources.srcDir(defaultConfig.map { it.destinationDir })
kotlin.sourceSets["main"].kotlin.srcDir(sharedSources.map { it.destinationDir })
kotlin.sourceSets["main"].kotlin.srcDir(buildInfo.map { layout.buildDirectory.dir("generated/info").get() })

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.foundation)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("net.java.dev.jna:jna-platform:5.17.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
}

tasks.register<JavaExec>("rwChecks") {
    dependsOn("testClasses")
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("app.vpn.client.data.RwChecksKt")
}

val androidSubscriptionTestSources by tasks.registering(Sync::class) {
    from("../app/src/main/java") { include("app/vpn/client/data/SubscriptionRepository.kt") }
    into(layout.buildDirectory.dir("generated/android-subscription-test"))
}
kotlin.sourceSets["test"].kotlin.srcDir(androidSubscriptionTestSources.map { it.destinationDir })

val currentOsName = System.getProperty("os.name").orEmpty().lowercase()
val isWindowsHost = currentOsName.startsWith("windows")
val isMacHost = currentOsName.startsWith("mac") || currentOsName.contains("darwin")
val isLinuxHost = !isWindowsHost && !isMacHost

compose.desktop {
    application {
        mainClass = "app.vpn.client.MainKt"
        nativeDistributions {
            // Compose собирает только формат текущей ОС: MSI (Windows), Deb (Linux), Dmg (macOS).
            // Portable tar.gz на Linux получается упаковкой каталога createDistributable в CI.
            when {
                isWindowsHost -> targetFormats(TargetFormat.Msi)
                isMacHost -> targetFormats(TargetFormat.Dmg)
                else -> targetFormats(TargetFormat.Deb)
            }
            // ASCII installer identity avoids Windows jpackage argument-file encoding failures.
            packageName = "KVN by Uncle Misha"
            packageVersion = prop("VERSION_NAME")
            vendor = "Uncle Misha"
            includeAllModules = true
            appResourcesRootDir.set(layout.projectDirectory.dir("resources"))
            windows {
                iconFile.set(layout.projectDirectory.file("icon.ico"))
                menu = true
                shortcut = true
                perUserInstall = false
                // Не меняйте: по этому номеру Windows понимает, что новая версия заменяет старую.
                upgradeUuid = "c93297b6-fdec-46c2-abc2-75e3701271be"
            }
            if (isLinuxHost) {
                linux {
                    shortcut = true
                    menuGroup = "Network"
                    appCategory = "Network"
                    debMaintainer = "Uncle Misha <support@unclemisha.ru>"
                }
            }
            if (isMacHost) {
                macOS {
                    bundleID = "ru.unclemisha.kvn"
                    dockName = "KVN"
                    setDockNameSameAsPackageName = false
                    appCategory = "public.app-category.utilities"
                }
            }
        }
    }
}
