pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "vpn-client"
// Android и Windows собираются отдельно, чтобы ошибка в одном клиенте не мешала другому.
if (providers.gradleProperty("withDesktop").isPresent) {
    include(":core", ":desktop")
} else {
    include(":core", ":app")
    if (providers.gradleProperty("withBenchmarks").isPresent) include(":baselineprofile")
}
