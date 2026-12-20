plugins { id("org.jetbrains.kotlin.jvm") }

dependencies {
    implementation("cafe.cryptography:curve25519-elisabeth:0.1.0")
    implementation("org.bouncycastle:bcprov-jdk15to18:1.86")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

tasks.register<JavaExec>("coreChecks") {
    group = "verification"
    description = "Проверки разбора подписок и сборки конфига Xray"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("app.vpn.core.CoreChecksKt")
    args(rootProject.file("../shared/fixtures").absolutePath)
}
tasks.named("check") { dependsOn("coreChecks") }

// Veil terminates at a loopback SOCKS5 bridge. Test each platform independently.
for (platform in listOf("Android", "Windows")) {
    val verifyBridge = tasks.register<JavaExec>("veil${platform}Routing") {
        group = "verification"
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("app.vpn.core.VeilRoutingChecksKt")
        args(platform)
        providers.gradleProperty("veilTestXray").orNull?.let { args(it) }
    }
    tasks.named("coreChecks") { dependsOn(verifyBridge) }
}
