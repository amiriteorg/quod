import XCTest

/// End-to-end flows on a simulator.
///
/// Every test launches with its own empty storage folder, a fixed day and an API base that nothing
/// listens on (`LaunchOptions`), so runs are repeatable and never reach api.quod.app. The look is
/// pinned through the arguments domain (Clean, Light) unless a test is about changing it.
@MainActor
final class QuodUITests: XCTestCase {
    private static let today = "2026-12-02"

    // MARK: Today and play

    func testTodayOpensPracticeAndUndoesADigit() throws {
        let app = launch()
        XCTAssertTrue(app.staticTexts["Today"].waitForExistence(timeout: 10))
        for level in ["Easy", "Medium", "Hard"] {
            XCTAssertTrue(app.buttons[level].exists, "Daily picker is missing \(level)")
        }

        openPractice(app, "easy")
        // Pick an empty cell other than the one selected on open, so the tap itself is proven.
        let target = try XCTUnwrap(emptyCells(app).allElementsBoundByIndex.last { !$0.isSelected })
        let (row, col) = try position(of: target)
        tapCell(target)
        XCTAssertTrue(waitUntil { self.cell(app, row, col).isSelected }, "Tapping the cell did not select it")

        app.buttons["5"].tap()
        XCTAssertTrue(waitUntil { self.cell(app, row, col).label.hasPrefix("Row \(row), column \(col), 5") },
                      "Digit not written: \(cell(app, row, col).label)")

        app.buttons["Undo"].tap()
        XCTAssertTrue(waitUntil { self.cell(app, row, col).label == "Row \(row), column \(col), empty" },
                      "Undo did not clear the cell: \(cell(app, row, col).label)")
    }

    func testHintsWalkThePuzzleToSolved() throws {
        let app = launch()
        openPractice(app, "easy")

        let hint = app.buttons["Hint"]
        // The banner's actions since the progressive hints: a nudge offers Reveal (or Show cell), then
        // Place N; chains step with Next or Apply & next; mistakes offer Clear it or Clear N.
        let action = app.buttons.matching(NSPredicate(
            format: "label BEGINSWITH 'Place ' OR label BEGINSWITH 'Clear ' OR label IN {'Next', 'Apply & next', 'Reveal', 'Show cell'}")).firstMatch
        let solved = app.staticTexts["Solved"]
        // An easy grid has about 50 open cells; each needs a hint and at most a few banner taps.
        var taps = 0
        while !solved.exists && taps < 400 {
            if action.exists { action.tap() } else { hint.tap() }
            taps += 1
        }
        XCTAssertTrue(solved.waitForExistence(timeout: 10), "Not solved after \(taps) taps")

        // The solve can be looked back on from its last digit to its first and forward again.
        let replay = app.buttons["Replay the solve"]
        XCTAssertTrue(replay.waitForExistence(timeout: 5))
        replay.tap()
        let title = app.navigationBars["Practice #1 · Easy"]
        XCTAssertTrue(title.waitForExistence(timeout: 5), "The replay did not open")
        let filled = NSPredicate(format: "label BEGINSWITH 'Row ' AND NOT label ENDSWITH ', empty'")
        XCTAssertTrue(waitUntil { app.buttons.matching(filled).count >= 81 }, "The replay does not start on the finished grid")
        title.buttons["Done"].tap()
        XCTAssertTrue(title.waitForNonExistence(timeout: 5))

        let done = app.buttons["Done"]
        XCTAssertTrue(done.waitForExistence(timeout: 5))
        done.tap()
        XCTAssertTrue(app.staticTexts["Today"].waitForExistence(timeout: 5))
    }

    func testNotesMarkACell() throws {
        let app = launch()
        openPractice(app, "easy")
        app.buttons["Notes"].tap()
        XCTAssertTrue(app.buttons["Notes on"].waitForExistence(timeout: 5))

        let target = try XCTUnwrap(emptyCells(app).allElementsBoundByIndex.last)
        let (row, col) = try position(of: target)
        tapCell(target)
        app.buttons["3"].tap()
        XCTAssertTrue(waitUntil { self.cell(app, row, col).label.contains("notes") },
                      "No pencil mark: \(cell(app, row, col).label)")
        XCTAssertTrue(cell(app, row, col).label.hasSuffix("notes 3"))

        // The same key again takes the mark back out.
        app.buttons["3"].tap()
        XCTAssertTrue(waitUntil { self.cell(app, row, col).label == "Row \(row), column \(col), empty" })
    }

    // MARK: Settings

    func testSettingsSurviveARelaunch() throws {
        let root = makeStorageRoot()
        var app = launch(root: root, pinLook: false)
        openSettings(app)
        // Write a known starting point first, so a value left by an earlier run cannot pass the test.
        app.buttons["style.clean"].tap()
        app.buttons["Light"].tap()
        let book = app.buttons["style.book"]
        book.tap()
        app.buttons["Dark"].tap()
        XCTAssertTrue(waitUntil { book.isSelected })
        XCTAssertTrue(app.buttons["Dark"].isSelected)
        app.buttons["Done"].tap()
        XCTAssertTrue(app.navigationBars["Settings"].waitForNonExistence(timeout: 5))

        app.terminate()
        app = launch(root: root, pinLook: false)
        openSettings(app)
        XCTAssertTrue(app.buttons["style.book"].isSelected, "Style did not persist")
        XCTAssertFalse(app.buttons["style.clean"].isSelected)
        XCTAssertTrue(app.buttons["Dark"].isSelected, "Appearance did not persist")
    }

    // MARK: Archive

    func testArchiveOpensAnEarlierDaily() throws {
        // A day in another month than the real one, so the calendar must follow -QuodToday.
        let app = launch(today: "2026-11-15")
        app.tabBars.buttons["Archive"].tap()
        XCTAssertTrue(app.staticTexts["November 2026"].waitForExistence(timeout: 5), "Archive did not open on the injected month")

        let days = app.buttons.matching(NSPredicate(format: "label ENDSWITH ' of 3 solved'"))
        XCTAssertEqual(days.count, 30)
        XCTAssertFalse(app.buttons["Monday, November 16, 0 of 3 solved"].isEnabled, "A future day is playable")
        let past = app.buttons["Saturday, November 14, 0 of 3 solved"]
        XCTAssertTrue(past.isEnabled)
        past.tap()

        XCTAssertTrue(app.staticTexts["Archive solves don’t extend your streak"].waitForExistence(timeout: 5))
        let levels = ["Easy", "Medium", "Hard"].map { level in
            app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", level)).firstMatch
        }
        for level in levels { XCTAssertTrue(level.exists, "Day sheet is missing a level") }
        levels[0].tap()
        XCTAssertTrue(app.otherElements["Sudoku grid"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.staticTexts["Daily · Nov 14"].exists)
    }

    // MARK: Widget links

    /// A puzzle left open from another tab could swallow the link, and today’s puzzle would then not
    /// open again until the app was restarted.
    func testAWidgetLinkOpensTodayOverAnArchivePuzzle() throws {
        let app = launch()
        app.tabBars.buttons["Archive"].tap()
        let past = app.buttons["Tuesday, December 1, 0 of 3 solved"]
        XCTAssertTrue(past.waitForExistence(timeout: 5))
        past.tap()
        let easy = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Easy'")).firstMatch
        XCTAssertTrue(easy.waitForExistence(timeout: 5))
        easy.tap()
        XCTAssertTrue(app.staticTexts["Daily · Dec 1"].waitForExistence(timeout: 10))

        try follow("quod://daily/hard")
        XCTAssertTrue(app.staticTexts["Daily · Dec 2"].waitForExistence(timeout: 10), "The link did not open today's puzzle")
        XCTAssertFalse(app.staticTexts["Daily · Dec 1"].exists)
        app.buttons["Back"].tap()
        XCTAssertTrue(app.staticTexts["Today"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["Hard"].isSelected, "Today is not on the level the link named")
    }

    // MARK: Techniques

    func testATechniqueOpensItsLesson() throws {
        let app = launch()
        let card = app.buttons["learn"]
        scrollTo(card, in: app)
        card.tap()
        let rows = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'technique.'"))
        XCTAssertTrue(rows.firstMatch.waitForExistence(timeout: 5))
        rows.firstMatch.tap()
        XCTAssertTrue(app.navigationBars["Naked single"].waitForExistence(timeout: 5), "The lesson did not open")
        XCTAssertTrue(app.otherElements["Sudoku grid"].exists, "The lesson has no board")
        app.buttons["Done"].tap()
        XCTAssertTrue(app.navigationBars["Techniques"].waitForExistence(timeout: 5))
    }

    // MARK: Friends

    func testSignInChecksTheUsernameAsYouType() throws {
        let app = launch()
        app.tabBars.buttons["Friends"].tap()
        let open = app.buttons["openSignIn"]
        XCTAssertTrue(open.waitForExistence(timeout: 5))
        XCTAssertEqual(open.label, "Create account or sign in")
        open.tap()

        let username = app.textFields["username"]
        let password = app.secureTextFields["password"]
        let submit = app.buttons["submit"]
        XCTAssertTrue(username.waitForExistence(timeout: 5))
        XCTAssertFalse(submit.isEnabled)

        // A good password first, so only the username can hold submit back. Under automation the
        // simulator drops keys typed into a new-password field, so it goes in on the Sign in tab (a
        // plain password field) and carries over.
        app.segmentedControls.buttons["Sign in"].tap()
        password.tap()
        XCTAssertTrue(waitUntil { (password.value(forKey: "hasKeyboardFocus") as? Bool) == true }, "No keyboard focus")
        password.typeText("correct horse")
        XCTAssertEqual((password.value as? String)?.count, 13, "The password did not go in whole")
        app.segmentedControls.buttons["Create account"].tap()
        XCTAssertTrue(app.navigationBars["Create account"].waitForExistence(timeout: 3))
        XCTAssertEqual((password.value as? String)?.count, 13)
        XCTAssertFalse(submit.isEnabled)

        // All username edits happen in one focus, so the cursor stays at the end of the text.
        username.tap()
        username.typeText("ab")
        XCTAssertTrue(app.staticTexts["3–20 characters"].waitForExistence(timeout: 3))
        XCTAssertFalse(submit.isEnabled, "Submit enabled for a two-letter name")
        username.typeText("!c")
        XCTAssertTrue(app.staticTexts["Letters, numbers, _ and . only"].waitForExistence(timeout: 3))
        XCTAssertFalse(submit.isEnabled, "Submit enabled for a name with a symbol")

        // A valid name clears the hint and enables submit.
        username.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 2) + "c_99")
        XCTAssertTrue(waitUntil { submit.isEnabled }, "Submit stayed disabled for '\(username.value as? String ?? "")'")
        XCTAssertFalse(app.staticTexts["Letters, numbers, _ and . only"].exists)
        XCTAssertFalse(app.staticTexts["3–20 characters"].exists)

        // Nothing listens on the test API, so the attempt fails at once and says the app is offline.
        submit.tap()
        let error = app.descendants(matching: .any)["signInError"]
        XCTAssertTrue(error.waitForExistence(timeout: 10), "No error shown for an unreachable server")
        XCTAssertTrue(error.label.localizedCaseInsensitiveContains("offline"), "Unexpected error: \(error.label)")
    }

    // MARK: Me

    func testMeEditsTheProfileAndOpensTheStickerBook() throws {
        let app = launch()
        app.tabBars.buttons["Me"].tap()
        XCTAssertTrue(app.staticTexts["Guest"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.otherElements["Spark sticker"].exists)

        app.buttons["Edit profile"].tap()
        XCTAssertTrue(app.navigationBars["Edit profile"].waitForExistence(timeout: 5))
        let showcaseSpark = app.buttons["showcase.spark"]
        scrollTo(showcaseSpark, in: app)
        showcaseSpark.tap()
        XCTAssertTrue(waitUntil { showcaseSpark.isSelected })
        app.buttons["Save"].tap()
        XCTAssertTrue(app.navigationBars["Edit profile"].waitForNonExistence(timeout: 5))
        XCTAssertTrue(app.otherElements["Spark sticker"].waitForExistence(timeout: 5), "Showcase not shown after saving")

        let stickers = app.buttons.matching(NSPredicate(format: "label BEGINSWITH '3 of '")).firstMatch
        scrollTo(stickers, in: app)
        stickers.tap()
        XCTAssertTrue(app.navigationBars["Stickers"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label ENDSWITH ' collected'")).firstMatch.exists)
    }

    // MARK: - Helpers

    private func makeStorageRoot() -> URL {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("QuodUITests-\(UUID().uuidString)", isDirectory: true)
        addTeardownBlock { try? FileManager.default.removeItem(at: root) }
        return root
    }

    private func launch(root: URL? = nil, today: String = QuodUITests.today, pinLook: Bool = true) -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        var arguments = [
            "-QuodStorageRoot", (root ?? makeStorageRoot()).path,
            "-QuodToday", today,
            "-QuodAPIBase", "http://127.0.0.1:9",
            "-QuodUITest", "YES",
            "-AppleLanguages", "(en)",
            "-AppleLocale", "en_US",
        ]
        if pinLook { arguments += ["-quod.style", "clean", "-quod.appearance", "light"] }
        app.launchArguments = arguments
        app.launch()
        XCTAssertTrue(app.tabBars.buttons["Today"].waitForExistence(timeout: 15), "App did not finish launching")
        return app
    }

    /// Open a link as a widget does, with the app as it is: `XCUIApplication.open` would relaunch it.
    private func follow(_ link: String) throws {
        XCUIDevice.shared.system.open(try XCTUnwrap(URL(string: link)))
        // The simulator may ask first.
        let open = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Open"]
        if open.waitForExistence(timeout: 3) { open.tap() }
    }

    private func openPractice(_ app: XCUIApplication, _ level: String) {
        let row = app.buttons["practice.\(level)"]
        XCTAssertTrue(row.waitForExistence(timeout: 5))
        row.tap()
        XCTAssertTrue(app.otherElements["Sudoku grid"].waitForExistence(timeout: 15), "Puzzle did not open")
    }

    private func openSettings(_ app: XCUIApplication) {
        app.buttons["Settings"].tap()
        XCTAssertTrue(app.buttons["style.book"].waitForExistence(timeout: 5))
    }

    private func emptyCells(_ app: XCUIApplication) -> XCUIElementQuery {
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Row ' AND label ENDSWITH ', empty'"))
    }

    private func cell(_ app: XCUIApplication, _ row: Int, _ col: Int) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Row \(row), column \(col),")).firstMatch
    }

    /// "Row 4, column 7, empty" → (4, 7).
    private func position(of cell: XCUIElement) throws -> (Int, Int) {
        let numbers = cell.label.split(separator: ",").prefix(2).compactMap { Int($0.split(separator: " ").last ?? "") }
        guard numbers.count == 2 else { throw UnexpectedLabel(label: cell.label) }
        return (numbers[0], numbers[1])
    }

    private struct UnexpectedLabel: Error { let label: String }

    /// The board reads touches through one drag gesture, so cells are tapped by position.
    private func tapCell(_ cell: XCUIElement) {
        cell.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
    }

    private func scrollTo(_ element: XCUIElement, in app: XCUIApplication) {
        var swipes = 0
        let safeBottom = app.frame.maxY - 80
        while !(element.exists && element.isHittable && element.frame.midY < safeBottom) && swipes < 8 {
            app.swipeUp()
            swipes += 1
        }
        XCTAssertTrue(element.isHittable, "Could not scroll to \(element)")
    }

    /// Polls a condition the accessibility tree settles into after an animation.
    private func waitUntil(timeout: TimeInterval = 5, _ condition: () -> Bool) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        repeat {
            if condition() { return true }
            RunLoop.current.run(until: Date().addingTimeInterval(0.1))
        } while Date() < deadline
        return condition()
    }
}
