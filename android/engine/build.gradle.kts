plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation(libs.junit)
    // Only the tests read JSON: the parity fixtures in src/test/resources/fixtures (see fixtures/make-fixtures.ts).
    testImplementation(libs.kotlinx.serialization.json)
}

tasks.test {
    // The generator property tests compose a few hundred puzzles.
    maxHeapSize = "1g"
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
