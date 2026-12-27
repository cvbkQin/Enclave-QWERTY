"""T147. Compare two builds with real isolated preferences and simulated services.
Capture only the two system log sinks. Compile and check the real sinks separately.
"""
import os
import pathlib
import re
import subprocess
import tempfile
import uuid

from ai_integration import block, case, check, part, read, source


def instrumented():
    trace = read("Shared/AITrace.swift")
    sinks = re.findall(r'^\s*(?:Self|AITrace)\.logger\.info\((.+)\)$', trace, re.M)
    assert sinks == [r'"T147 \(rawValue, privacy: .public)"',
                     r'"T147 \(rawValue, privacy: .public) \(saved, privacy: .public)"']
    assert trace.count(".logger.") == 2
    assert not any(s in trace for s in ("SharedStorage", "UserDefaults", "FileManager", "URLSession", "print("))
    trace = re.sub(r'(?:Self|AITrace)\.logger\.info\(', 'print(', trace).replace(", privacy: .public", "")
    swift = source().replace("isDevBuild = false, isInternalBuild = false",
                             "isDevBuild = true, isInternalBuild = false, isPublicBuild = false")
    gate = block(read("Keyboard/KeyboardModel.swift"), "    @Published private(set) var gate:")
    swift = swift.replace("    var gate: AIGate?, afterConsent:", gate + "\n    var afterConsent:")
    # The preset gate, transport and UI state are all synthetic. Exercise the production
    # trace statements immediately around bytes(for:) without creating any URLSession.
    client = read("Shared/LLMClient.swift")
    code = part(client, "                #if ENCLAVE_AI_TRACE\n                AITrace.transport",
                "                if let http,")
    assert "try await session.bytes(for: request)" in code
    view = read("Keyboard/KeyboardView.swift")
    phase = block(view, "    private func tracePhase(")
    probe = """
    struct Stub {
        func bytes(for: Int) async throws -> (Int, Any?) { (0, nil) }
        func touch() {}
        enum Look { case hint, waiting, running, fresh, faded, other }
    """ + phase + """
        func probe() async throws {
            let session = self, activity = self, request = 0
    """ + code + """
            for look in [Look.hint, .waiting, .running, .fresh, .faded, .other] { tracePhase(look).emit() }
            errno = EIO
            AITrace.Fault.stat.emit()
            precondition(errno == EIO)
            AITrace.Fault.flock.emit()
            precondition(errno == EIO)
        }
    }
    try await Stub().probe()
    """
    return trace + "\n" + swift + "\n#if ENCLAVE_AI_TRACE\nif action == \"probe\" {\n" + probe + "}\n#endif\n"


def run(root):
    main = root / "main.swift"
    main.write_text(instrumented().replace('case "cleanup":', 'case "probe": break\ncase "cleanup":'))
    results = {}
    routes = {"polish": "K01", "ask": "K02", "wait": "K03", "center": "K04"}
    expected = {
        "normal": "G01 G03 G05 G07 R01 R02 R05 S01 S03 S04",
        "v7": "G01 G02", "upgrade": "G05 S04", "failedUpgrade": "E01 E02 G02",
        "lockDenied": "E01 E02 G04", "keyboardDenied": "E01 E02 G04",
        "hostPrepared": "C03 S04", "readOnly": "E01 C03 S04",
        "syncRetry": "D01 D04 S04", "syncDenied": "D01 D04 G05 R02 S04",
        "saveDenied": "R02 S01 C02 S02 R07",
        "revoked": "R01 G08 R07", "regranted": "R01 G08 R07",
        "cleared": "R01 G08 R07", "changed": "R01 G08 R07", "afterStream": "R02 S01 S02 R07",
    }
    for enabled in (False, True):
        dest = root / ("on" if enabled else "off")
        dest.mkdir()
        exe = dest / "probe"
        opts = ["-D", "ENCLAVE_AI_TRACE"] if enabled else []
        subprocess.run(["swiftc", "-suppress-warnings", *opts, "-module-cache-path", root / "modules",
                        main, "-o", exe], check=True)
        for scenario, sequence in expected.items():
            for route, start in routes.items():
                def observe(action, output):
                    codes, rows = [], []
                    for line in output.splitlines():
                        if line.startswith(("app ", "keyboard ")):
                            rows.append(line)
                            continue
                        assert enabled and re.fullmatch(r"T147 (?:[CDHGKRSV][0-9]{2}|E0[1-4] [1-9][0-9]*)", line)
                        codes.append(line.split()[1])
                    if enabled and action == route:
                        assert start in codes
                        ordered = iter(codes)
                        assert all(c in ordered for c in sequence.split()), (route, scenario, codes)
                    if enabled and action == "verify":
                        assert "H01" in codes and "H06" in codes
                        if scenario == "normal":
                            assert "H02" in codes
                        if scenario == "cleared":
                            assert "H03" in codes
                    return "\n".join(rows)

                row = case(dest, exe, scenario, route, observe)
                check(scenario, row)
                # One independent history-write race is kept under T147_HISTORY_RACE=1.
                # Compare every other field here, including actual requests, card and quota.
                if scenario == "syncRetry":
                    row = re.sub(r"app [12] true", "app * true", row)
                if enabled:
                    assert results[scenario, route] == row
                else:
                    results[scenario, route] = row
        probe = subprocess.check_output([exe, dest, "test.t147." + uuid.uuid4().hex, "probe", "probe"], text=True,
                                        env=dict(os.environ, HOME=str(root), CFFIXED_USER_HOME=str(root)))
        expected_codes = [f"T147 {c}" for c in "R03 R04 V01 V02 V03 V04 V04 V05".split()]
        assert probe.splitlines() == (expected_codes + ["T147 E03 5", "T147 E04 5"] if enabled else [])
    print("T147 diagnostic on/off pairs:", len(results), "passed; transport and view probes passed")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="ai-trace-") as folder:
        run(pathlib.Path(folder))
