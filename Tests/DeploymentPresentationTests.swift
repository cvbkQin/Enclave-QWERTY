import Foundation
import XCTest

final class DeploymentPresentationTests: XCTestCase {
    private typealias UI = DeploymentPresentation
    private typealias Model = DeploymentPresentation.ModelState
    private let start = Date(timeIntervalSinceReferenceDate: 1000)
    private func at(_ seconds: TimeInterval) -> Date { start.addingTimeInterval(seconds) }

    func testRoundBoundaryIsNotATimeout() {
        var trace = RimeDeployment(round: 1, foreground: true, at: start)
        trace.record(.compiling, foreground: true, at: at(118))
        XCTAssertEqual(UI.active(trace: trace, longWaiting: false, now: at(119.9)), .running)
        XCTAssertEqual(UI.active(trace: trace, longWaiting: false, now: at(120)), .longWait)
        let timeline = DeploymentTimeline(trace, at: at(120))
        XCTAssertEqual(timeline.total, 120)
        XCTAssertEqual(timeline.current, 2)
        XCTAssertEqual(timeline.rows.map(\.status), [.complete, .current, .pending])
        XCTAssertFalse(UI(dictionary: .longWait, model: .downloading, blocked: false).canRetry)
        XCTAssertEqual(UI.active(trace: trace, longWaiting: true, now: at(121)), .longWait)
        trace.record(.done, foreground: true, at: at(125))
        XCTAssertEqual(UI.active(trace: trace, longWaiting: true, now: at(126)), .checking)
        let next = RimeDeployment(round: 2, foreground: true, at: at(125))
        XCTAssertEqual(UI.active(trace: next, longWaiting: false, now: at(126)), .running)
        XCTAssertEqual(DeploymentTimeline(next, at: at(126)).total, 1)
    }

    func testForegroundAndEngineStepsKeepTheirOwnTimes() {
        var trace = RimeDeployment(round: 1, foreground: true, at: start)
        trace.record(.dictionaries, foreground: true, at: at(3))
        trace.record(.waitingForEngine, foreground: true, at: at(4))
        trace.record(.startingEngine, foreground: true, at: at(10))
        trace.record(.compiling, foreground: true, at: at(12))
        trace.record(.compiling, foreground: false, at: at(14))
        trace.record(.compiling, foreground: true, at: at(198))
        let time = DeploymentTimeline(trace, at: at(204))
        XCTAssertEqual(time.current, 192)
        XCTAssertEqual(time.total, 204)
        XCTAssertEqual(time.rows.map(\.step), [.files, .dictionaries, .engine, .build, .publish])
        XCTAssertEqual(time.rows.map(\.seconds), [3, 1, 8, 192, nil])
        trace.record(.finishingEngine, foreground: true, at: at(205))
        let later = DeploymentTimeline(trace, at: at(207))
        XCTAssertEqual(later.current, 2)
        XCTAssertEqual(later.rows[3].seconds, 195)
    }

    func testReuseSkipsUnobservedStepsAndStopsClock() {
        var trace = RimeDeployment(round: 1, foreground: true, at: start)
        trace.record(.validating, foreground: true, at: at(1))
        trace.record(.finishing, foreground: true, at: at(4))
        trace.record(.done, foreground: true, at: at(5))
        let time = DeploymentTimeline(trace, at: at(999))
        XCTAssertEqual(time.rows.map(\.step), [.files, .publish])
        XCTAssertTrue(time.rows.allSatisfy { $0.status == .complete })
        XCTAssertEqual(time.total, 5)
        XCTAssertNil(time.current)
    }

    func testLockFailureDoesNotMarkEngineAsComplete() {
        var trace = RimeDeployment(round: 1, foreground: true, at: start)
        trace.record(.waitingForEngine, foreground: true, at: at(3))
        trace.record(.finishing, foreground: true, at: at(10))
        trace.record(.failed, foreground: true, at: at(11))
        let result = DeploymentTimeline(trace, at: at(200))
        XCTAssertEqual(result.rows.last?.status, .failed)
        XCTAssertEqual(result.rows.last?.step, .engine)
        XCTAssertEqual(result.total, 11)
    }

    func testClockRollbackAndEvictedStartDoNotProduceFictitiousDurations() {
        var trace = RimeDeployment(round: 1, foreground: true, at: start)
        trace.record(.compiling, foreground: true, at: at(10))
        XCTAssertNil(DeploymentTimeline(trace, at: at(8)).total)
        for index in 1...52 {
            trace.record(.compiling, foreground: index.isMultiple(of: 2), at: at(10 + Double(index)))
        }
        let time = DeploymentTimeline(trace, at: at(190))
        XCTAssertNil(time.current)
        XCTAssertNil(time.rows.first?.seconds)
        XCTAssertEqual(time.total, 190)
        trace.record(.publishing, foreground: true, at: at(8))
        XCTAssertNil(DeploymentTimeline(trace, at: at(191)).current)
    }

    func testOnlyStoppedRecoveryWithMatchingTraceCountsAsInterruption() {
        let old = RimeDeployment(round: 1, foreground: true, at: start)
        let resumed = RimeDeployment(round: 1, foreground: true, recovering: true, at: at(90))
        XCTAssertEqual(UI.stopped(trace: old, interruption: old), .failed)
        XCTAssertEqual(UI.stopped(trace: resumed, interruption: old), .failed)
        XCTAssertEqual(UI.stopped(trace: resumed, interruption: resumed), .interrupted)
        XCTAssertEqual(UI.active(trace: resumed, longWaiting: false, now: at(100)), .running)
        let time = DeploymentTimeline(resumed, at: at(6000), interrupted: true)
        XCTAssertNil(time.total)
        XCTAssertNil(time.current)
        XCTAssertEqual(time.rows.last?.status, .failed)
        XCTAssertNil(time.rows.last?.seconds)
    }

    func testConflictingTasksNeverAllowRetryOrMaintenance() {
        let busy: [Model] = [.downloading, .retrying, .verifying, .awaitingForeground, .awaitingDeployment,
                             .deploying(verified: true), .deploying(verified: false)]
        for model in busy {
            for state in [UI.DictionaryState.failed, .interrupted, .ready, .waiting] {
                let ui = UI(dictionary: state, model: model, blocked: false)
                XCTAssertFalse(ui.canRetry)
                XCTAssertFalse(ui.canMaintain)
                XCTAssertFalse(ui.canApplyPending)
            }
        }
        for stage in [UI.DictionaryState.running, .longWait, .checking, .waiting] {
            let ui = UI(dictionary: stage, model: .absent, blocked: false)
            XCTAssertFalse(ui.canRetry)
            XCTAssertFalse(ui.canChangeModel)
        }
        XCTAssertFalse(UI(dictionary: .waiting, model: .absent, blocked: true).canApplyPending)
        XCTAssertTrue(UI(dictionary: .waiting, model: .absent, blocked: false).canApplyPending)
    }

    func testRetryClosesAsSoonAsDeploymentIsStarted() {
        for state in [UI.DictionaryState.failed, .interrupted] {
            XCTAssertTrue(UI(dictionary: state, model: .retained, blocked: false).canRetry)
            XCTAssertFalse(UI(dictionary: state, model: .retained, blocked: true).canRetry)
        }
        XCTAssertFalse(UI(dictionary: .running, model: .retained, blocked: false).canRetry)
        let ready = UI(dictionary: .ready, model: .enabled, blocked: false)
        XCTAssertFalse(ready.canRetry)
        XCTAssertTrue(ready.canMaintain)
    }

    func testArrivalDuringAnotherRoundRequiresMatchingGeneration() {
        let waiting = GrammarModel.InstallationStep.deployment(active: "+gram:2", running: "+gram:1", foreground: true)
        let adopted = GrammarModel.InstallationStep.deployment(active: "+gram:2", running: "+gram:2", foreground: true)
        func saved(_ step: GrammarModel.InstallationStep, _ proof: Bool) -> Model {
            UI.savedModel(dictionary: .running, enabled: true, step: step,
                          matchesPublished: false, installFailed: false, verified: proof)
        }
        XCTAssertEqual(saved(waiting, true), .awaitingDeployment)
        XCTAssertEqual(saved(adopted, true), .deploying(verified: true))
        XCTAssertEqual(saved(adopted, false), .deploying(verified: false))
        XCTAssertEqual(saved(.verifying, false), .verifying)
    }

    func testPublicationRequiresEnabledMatchingFileAndFinalResult() {
        func model(_ dictionary: UI.DictionaryState, _ step: GrammarModel.InstallationStep? = nil,
                   enabled: Bool = true, published: Bool = true, failed: Bool = false) -> Model {
            UI.savedModel(dictionary: dictionary, enabled: enabled, step: step,
                          matchesPublished: published, installFailed: failed, verified: false)
        }
        XCTAssertEqual(model(.ready), .enabled)
        XCTAssertEqual(model(.ready, enabled: false), .off)
        XCTAssertEqual(model(.ready, published: false), .awaitingDeployment)
        XCTAssertEqual(model(.ready, failed: true), .retained)
        XCTAssertEqual(model(.waiting, .awaitingForeground), .awaitingForeground)
        XCTAssertEqual(model(.ready, .awaitingDeployment), .awaitingDeployment)
        XCTAssertEqual(model(.failed), .retained)
        XCTAssertEqual(model(.interrupted), .retained)
        XCTAssertEqual(model(.running, .deploying, failed: true), .deploying(verified: false))
        XCTAssertEqual(model(.checking), .awaitingDeployment)
    }

    func testBothEntrancesPrioritizeErrorsAndLongWait() {
        func summary(_ stage: UI.DictionaryState, _ model: Model) -> UI.Summary {
            UI(dictionary: stage, model: model, blocked: false).summary
        }
        XCTAssertEqual(summary(.ready, .verifying), .model(.verifying))
        XCTAssertEqual(summary(.ready, .downloading), .model(.downloading))
        XCTAssertEqual(summary(.ready, .enabled), .dictionary(.ready))
        XCTAssertEqual(summary(.longWait, .downloading), .dictionary(.longWait))
        XCTAssertEqual(summary(.longWait, .verificationFailed), .model(.verificationFailed))
        XCTAssertEqual(summary(.failed, .retained), .dictionary(.failed))
        XCTAssertEqual(summary(.interrupted, .verifying), .dictionary(.interrupted))
        XCTAssertTrue(UI(dictionary: .ready, model: .paused, blocked: false).baseOnly)
    }

    func testDownloadPercentageRequiresConsistentMeasuredTotal() {
        XCTAssertNil(UI.fraction(received: 176, reported: nil))
        XCTAssertNil(UI.fraction(received: 176, reported: -1))
        XCTAssertNil(UI.fraction(received: 176, reported: 0))
        XCTAssertNil(UI.fraction(received: 176, reported: 175))
        XCTAssertNil(UI.fraction(received: -1, reported: 391))
        XCTAssertEqual(UI.fraction(received: 176, reported: 352), 0.5)
        XCTAssertEqual(UI.fraction(received: 352, reported: 352), 1)
    }

    func testOrdinaryRetryAndAutomaticContinuationAreDifferentEvenWithSameRoundNumber() {
        let second = RimeDeployment(round: 2, foreground: true, at: start)
        XCTAssertEqual(UI.heading(second, continuing: false), .stage)
        XCTAssertEqual(UI.heading(second, continuing: true), .applyingLatest)
        let recovery = RimeDeployment(round: 3, foreground: true, recovering: true, at: start)
        XCTAssertEqual(UI.heading(recovery, continuing: false), .recovering)
    }

    func testOnlyFirstDownloadCanStartDuringBaseInstallation() {
        for state in [UI.DictionaryState.running, .longWait] {
            let empty = UI(dictionary: state, model: .absent, blocked: false)
            XCTAssertTrue(empty.canStartFirstDownload)
            XCTAssertFalse(empty.canChangeModel)
            XCTAssertFalse(UI(dictionary: state, model: .absent, blocked: true).canStartFirstDownload)
            let other: [Model] = [.paused, .retrying, .downloadFailed, .verificationFailed, .verifying, .retained,
                                  .downloading, .awaitingDeployment, .deploying(verified: true), .off, .enabled]
            for model in other {
                let ui = UI(dictionary: state, model: model, blocked: false)
                XCTAssertFalse(ui.canStartFirstDownload)
                XCTAssertFalse(ui.canChangeModel)
            }
        }
    }
}
