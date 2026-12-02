// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "QuodKit",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [
        .library(name: "QuodCore", targets: ["QuodCore"]),
        .library(name: "SudokuEngine", targets: ["SudokuEngine"]),
        .library(name: "SudokuGame", targets: ["SudokuGame"]),
    ],
    targets: [
        // Shared shell for every Quod game: themes, haptics, storage, days and streaks.
        .target(name: "QuodCore", resources: [.process("Resources")]),
        // Pure Sudoku logic: solver, human-technique grader, seeded generator. No UI.
        .target(name: "SudokuEngine"),
        // The Sudoku game module: session state, records, trophies and SwiftUI screens.
        .target(name: "SudokuGame", dependencies: ["QuodCore", "SudokuEngine"]),
        .testTarget(name: "SudokuEngineTests", dependencies: ["SudokuEngine"]),
        .testTarget(name: "SudokuGameTests", dependencies: ["SudokuGame", "SudokuEngine", "QuodCore"]),
        .testTarget(name: "QuodCoreTests", dependencies: ["QuodCore"]),
    ]
)
