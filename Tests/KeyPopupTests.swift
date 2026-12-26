import XCTest

final class KeyPopupTests: XCTestCase {
    func testDefaultAndLegacySettings() throws {
        XCTAssertTrue(EnclaveSettings().keyPopup)
        for json in [#"{"keySound":false}"#, #"{"keySound":false,"keyPopup":null}"#,
                     #"{"keySound":false,"keyPopup":"off"}"#] {
            let settings = try JSONDecoder().decode(EnclaveSettings.self, from: Data(json.utf8))
            XCTAssertTrue(settings.keyPopup)
            XCTAssertFalse(settings.keySound)
        }
    }

    func testOffSurvivesReloadAndCanBeReenabled() throws {
        var settings = EnclaveSettings()
        settings.keyHaptics = false
        for enabled in [false, true] {
            settings.keyPopup = enabled
            let data = try JSONEncoder().encode(settings)
            settings = try JSONDecoder().decode(EnclaveSettings.self, from: data)
            XCTAssertEqual(settings.keyPopup, enabled)
            XCTAssertTrue(settings.keySound)
            XCTAssertFalse(settings.keyHaptics)
        }
    }

    func testSyncKeepsLocalPreference() {
        var local = EnclaveSettings()
        local.keyPopup = false
        SyncMerge.StyleProfile(settings: EnclaveSettings()).apply(to: &local)
        SyncMerge.EndpointProfile(settings: EnclaveSettings(), keys: [:]).apply(to: &local)
        XCTAssertFalse(local.keyPopup)
    }

    /// 全键盘（包括数字符号页和浮动键盘）开时用气泡，关时用变色。功能键始终能变色。
    func testFullKeyboardPressAndRelease() {
        for enabled in [true, false] {
            let policy = KeyPopupPolicy(enabled: enabled, nineGrid: false, fullWidthPad: false)
            XCTAssertEqual(policy.showsPopups, enabled)
            XCTAssertEqual(policy.highlightsKey(pressed: true, typesCharacter: true), !enabled)
            XCTAssertTrue(policy.highlightsKey(pressed: true, typesCharacter: false))
            XCTAssertFalse(policy.highlightsKey(pressed: false, typesCharacter: true))
            XCTAssertFalse(policy.highlightsKey(pressed: false, typesCharacter: false))
        }
    }

    func testNineGridAndFullWidthPadAlwaysHighlightCharacterKeys() {
        for enabled in [true, false] {
            for (nineGrid, fullWidthPad) in [(true, false), (false, true), (true, true)] {
                let policy = KeyPopupPolicy(enabled: enabled, nineGrid: nineGrid, fullWidthPad: fullWidthPad)
                XCTAssertFalse(policy.showsPopups)
                XCTAssertTrue(policy.highlightsKey(pressed: true, typesCharacter: true))
                XCTAssertFalse(policy.highlightsKey(pressed: false, typesCharacter: true))
            }
        }
    }
}
