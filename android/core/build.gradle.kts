plugins { id("org.jetbrains.kotlin.jvm") }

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
