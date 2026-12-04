plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    // Saved games, records, the store, storage and the profile look come from :game.
    api(project(":game"))
    testImplementation(libs.junit)
}

// Desktop JDKs refuse PATCH in HttpURLConnection; UrlConnectionTransport then sets the method by
// reflection, which JDK 17 allows only with these packages opened. Android needs neither.
val openForPatch = listOf(
    "--add-opens", "java.base/java.net=ALL-UNNAMED",
    "--add-opens", "java.base/sun.net.www.protocol.https=ALL-UNNAMED",
)

tasks.test {
    maxHeapSize = "1g"
    jvmArgs(openForPatch)
    // The live-server check runs only from `integrationTest`.
    exclude("**/LiveServerTest*")
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// Opt-in: the whole client against a running API (see README, "Online"). Not part of `check`.
//   ./gradlew :online:integrationTest -PquodApi=http://localhost:8787/v1
val quodApi = providers.gradleProperty("quodApi")
tasks.register<Test>("integrationTest") {
    description = "Runs LiveServerTest against the API at -PquodApi."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    filter { includeTestsMatching("app.quod.online.LiveServerTest") }
    maxHeapSize = "1g"
    jvmArgs(openForPatch)
    // Never cached or skipped as up to date: the server is the thing under test.
    outputs.upToDateWhen { false }
    inputs.property("quodApi", quodApi.orElse(""))
    doFirst {
        val api = quodApi.orNull ?: throw GradleException("Set -PquodApi=<base URL>, e.g. http://localhost:8787/v1")
        systemProperty("quod.api", api)
    }
    testLogging {
        events("passed", "failed", "standardOut")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStandardStreams = true
    }
}
