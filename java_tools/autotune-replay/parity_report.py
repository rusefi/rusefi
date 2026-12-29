"""Summarize required VE suites from Gradle's JUnit XML, including optional board skips."""
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
SUITES = {
    "java_console/models": ["LiveReferenceTraceTest", "DelayParityTest", "LiveOfflineParityTest", "TrimRecoveryTest"],
    "java_console/ui": ["VeLivePaneReferenceTraceTest"],
    "java_tools/autotune-replay": ["OfflineReplayTest"],
}

print("### VE autotune regression tests\n")
print("| Suite | Passed | Skipped | Failed |")
print("| --- | ---: | ---: | ---: |")
failed = False
for module, suites in SUITES.items():
    results = ROOT / module / "build/test-results/test"
    for name in suites:
        files = list(results.glob(f"TEST-*.{name}.xml"))
        if len(files) != 1:
            print(f"| {name} | Missing or ambiguous report | | |")
            failed = True
            continue
        cases = ET.parse(files[0]).findall("testcase")
        skipped = [case.get("name") for case in cases if case.find("skipped") is not None]
        errors = sum(case.find("error") is not None or case.find("failure") is not None for case in cases)
        passed = len(cases) - len(skipped) - errors
        print(f"| {name} | {passed} | {len(skipped)} | {errors} |")
        optional = {"warmHd81Ride()", "twoBankHd81Replay()", "freeRevRecordingFailsCoolantGate()",
                    "julyRecordingFailsCoolantGateAndIncludesLowVoltage()"} if name == "OfflineReplayTest" else set()
        if errors or not passed or set(skipped) - optional:
            failed = True
raise SystemExit(failed)
