import XCTest

final class FeatureBadgesTests: XCTestCase {
    typealias Build = FeatureBadges.Build
    typealias Schedule = FeatureBadges.Schedule
    private let legacy: Set<AppFeature> = [
        .qwertyCorrection, .nineKeyCorrection, .traditionalOutput, .clipboardAutoSave,
        .backup, .iCloudSync, .answerOptimization
    ]
    private let additions: Set<AppFeature> = [
        .keyPopups, .phraseShortcut, .dictionarySearch, .handPickedEmoji, .deploymentDetails
    ]
    // 虚构构建。相邻的两次商店更新不一定是相邻构建号。
    private let a = Build(version: "1.0", number: "100")
    private let b = Build(version: "1.1", number: "150")
    private let c = Build(version: "2.0", number: "240")

    func testCurrentPhoneAndPadInventory() {
        XCTAssertEqual(FeatureBadges.included(device: .phone, handPickedEmoji: true), legacy.union(additions))
        XCTAssertEqual(FeatureBadges.included(device: .phone, handPickedEmoji: false),
                       legacy.union(additions).subtracting([.handPickedEmoji]))
        for hasSupport in [false, true] {
            XCTAssertEqual(FeatureBadges.included(device: .other, handPickedEmoji: hasSupport), legacy)
            XCTAssertEqual(FeatureBadges.included(device: .pad, handPickedEmoji: hasSupport),
                           legacy.union([.padLetterHold, .padPhraseShortcut]))
        }
        let compiled = FeatureBadges.included(device: .phone, handPickedEmoji: FeatureBadges.hasHandPickedEmoji)
        let result = FeatureBadges.schedule.badges(included: compiled, build: nil, verifiedProduction: false,
                                                   testBuild: true)
        XCTAssertEqual(result.visible, compiled)
        XCTAssertTrue(legacy.isSubset(of: result.visible))
    }

    func testPadFeaturesFollowTheirOwnFirstRelease() {
        let pad = FeatureBadges.included(device: .pad, handPickedEmoji: true)
        let first = legacy.union(additions).union([.padLetterHold])
        let next = Schedule(released: [first], nominated: b)
        // 第一批含手机入口和 iPad 长按。iPad 直达键到下一次才随正式版上线。
        XCTAssertEqual(next.badges(included: pad, build: b, verifiedProduction: true, testBuild: true).visible, pad)
        XCTAssertEqual(next.badges(included: pad, build: b, verifiedProduction: true, testBuild: false).visible,
                       [.padPhraseShortcut])
        let after = Schedule(released: [first, [.padPhraseShortcut]], nominated: c)
        XCTAssertEqual(after.badges(included: pad, build: c, verifiedProduction: false, testBuild: true).visible,
                       [.padPhraseShortcut])
        XCTAssertTrue(after.badges(included: pad, build: c, verifiedProduction: true, testBuild: false).visible.isEmpty)
    }

    func testSameBinaryRetainsOldBadgesUnlessNominatedAndVerifiedInProduction() {
        let included = legacy.union(additions)
        let selected = Schedule(released: [legacy], nominated: b)
        for installed in [b, a, Build(version: "1.1", number: "149"), Build(version: "1.2", number: "150"), nil] {
            for verified in [true, false] {
                for test in [true, false] {
                    let badges = selected.badges(included: included, build: installed,
                                                  verifiedProduction: verified, testBuild: test)
                    XCTAssertEqual(badges.visible, installed == b && verified && !test ? additions : included)
                }
            }
        }
        // 默认测试、改选、撤回。没有指定构建和读不到当前构建不构成匹配。
        for nomination in [nil, c] {
            let plan = Schedule(released: [legacy], nominated: nomination)
            for installed in [nil, b] {
                XCTAssertEqual(plan.badges(included: included, build: installed, verifiedProduction: true,
                                           testBuild: false).visible, included)
            }
        }
    }

    func testAdjacentReleasesAndDeferredFeature() {
        let first: Set<AppFeature> = [.keyPopups]
        let deferred: Set<AppFeature> = [.dictionarySearch]
        let next: Set<AppFeature> = [.phraseShortcut]
        let all = first.union(deferred).union(next)
        let beforeA = Schedule(released: [], nominated: a)
        XCTAssertEqual(beforeA.badges(included: first.union(deferred), build: a, verifiedProduction: false,
                                      testBuild: false).visible, first.union(deferred))
        XCTAssertEqual(beforeA.badges(included: first, build: a, verifiedProduction: true,
                                      testBuild: false).visible, first)
        let beforeB = Schedule(released: [first], nominated: b)
        for installed in [a, b, c] {
            XCTAssertEqual(beforeB.badges(included: all, build: installed, verifiedProduction: false,
                                          testBuild: false).visible, all)
        }
        let second = deferred.union(next)
        XCTAssertEqual(beforeB.badges(included: all, build: b, verifiedProduction: true,
                                      testBuild: false).visible, second)
        let beforeC = Schedule(released: [first, second], nominated: c)
        XCTAssertEqual(beforeC.badges(included: all, build: c, verifiedProduction: false,
                                      testBuild: false).visible, second)
        XCTAssertTrue(beforeC.badges(included: all, build: c, verifiedProduction: true,
                                     testBuild: false).visible.isEmpty)
        let afterC = Schedule(released: [first, second, []], nominated: nil)
        XCTAssertTrue(afterC.badges(included: all, build: nil, verifiedProduction: false,
                                    testBuild: false).visible.isEmpty)
    }

    func testConditionalBadgesRespectAccountReadAndRunningStates() {
        for retained in [true, false] {
            let badges = FeatureBadges(visible: retained ? legacy : additions)
            for enabled in [true, false] {
                for available in [true, false] {
                    XCTAssertEqual(badges.showsCloudSync(accountAvailable: available, enabled: enabled),
                                   retained && available && !enabled)
                }
            }
            for answer in [true, false] {
                for seen in [true, false] {
                    for running in [true, false] {
                        XCTAssertEqual(badges.showsAnswerOptimization(answer: answer, seen: seen, running: running),
                                       retained && answer && !seen && !running)
                    }
                }
            }
        }
    }
}
