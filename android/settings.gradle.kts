// Quod for Android: a native Kotlin + Jetpack Compose port of the iPhone app (../Packages/QuodKit).
pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "quod"

// Pure Sudoku logic (SudokuEngine): solver, grader, seeded generator. Plain JVM, no Android.
include(":engine")
// Game rules and state (SudokuGame/Model, the offline parts of QuodCore). Plain JVM, no Android.
include(":game")
// Accounts, leaderboards, friends and cross-device sync against api.quod.app (QuodOnline and
// SudokuStore+Sync). Plain JVM, no Android; depends on :game.
include(":online")
// The Android app: Compose screens, theme, haptics, storage.
include(":app")
