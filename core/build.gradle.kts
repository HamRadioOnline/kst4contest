plugins {
    java
}

// No user-interface technology here: the domain layer observes through
// kst4contest.observe and hands UI work over via UiDispatcher.

dependencies {
    // JUnit and Mockito are test-only. Until #62 a handful of test classes sat under
    // src/main/java and dragged both onto the runtime classpath of the shipped app.
    implementation(libs.jetbrains.annotations)
    implementation(libs.sqlite.jdbc)
    implementation(libs.jlayer)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockito.core)
    testImplementation(libs.mockito.junit.jupiter)
    // Gradle 9 no longer adds the launcher implicitly.
    testRuntimeOnly(libs.junit.platform.launcher)
}

// Build values the running application needs (version, update repository, feed URL,
// public keys). Written as a resource so they travel inside the JAR.
val generatedBuildInfoDirectory = layout.buildDirectory.dir("generated/build-info")

val generateBuildInfo by tasks.registering(WriteProperties::class) {
    description = "Writes kst4contest/build-info.properties into the core JAR"
    group = "build"

    // Local copy: the provider must not capture the script-level val (configuration cache).
    val output = generatedBuildInfoDirectory
    destinationFile.set(output.map { it.file("kst4contest/build-info.properties") })

    fun value(name: String, default: Provider<String>): Provider<String> =
        providers.gradleProperty(name).orElse(default)

    property("appVersion", value("appVersion",
        providers.gradleProperty("composePackageVersion").map { "$it-dev" }))
    property("updateRepository", value("updateRepository", provider { "HamRadioOnline/kst4contest" }))
    property("updateFeedUrl", value("updateFeedUrl",
        provider { "https://kst4contest.hamradioonline.de/kst4ContestVersionInfo.xml" }))
    // The official keys do not exist yet; an empty key disables the matching check.
    property("updateReleaseKey", value("updateReleaseKey", provider { "" }))
    property("updateFeedKey", value("updateFeedKey", provider { "" }))
}

sourceSets["main"].resources.srcDir(generatedBuildInfoDirectory)

tasks.named("processResources") { dependsOn(generateBuildInfo) }
