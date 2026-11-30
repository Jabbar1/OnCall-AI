#!/usr/bin/env python3
"""Report actual synthetic replay results without echoing logs or test payloads."""

import json
import sys
from pathlib import Path
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
manifest = json.loads((ROOT / "examples/pilot/replay-cases.json").read_text(encoding="utf-8"))
result_dir = ROOT / "build/test-results/pilotReplay"
observed = {}

for report in sorted(result_dir.glob("TEST-*.xml")):
    for case in ElementTree.parse(report).getroot().iterfind("testcase"):
        method = case.attrib["name"].split("(")[0]
        key = f'{case.attrib["classname"]}.{method}'
        status = "PASS"
        if case.find("failure") is not None or case.find("error") is not None:
            status = "FAIL"
        elif case.find("skipped") is not None:
            status = "SKIPPED"
        observed.setdefault(key, []).append((status, float(case.attrib["time"])))

scenarios = []
for case in manifest["scenarios"]:
    matches = observed.get(case["test"], [])
    if len(matches) == 1:
        status, seconds = matches[0]
    else:
        status, seconds = ("MISSING" if not matches else "AMBIGUOUS"), None
    scenarios.append({**case, "status": status, "testSeconds": seconds})

print(json.dumps({
    "schemaVersion": manifest["schemaVersion"],
    "mode": manifest["mode"],
    "passed": sum(case["status"] == "PASS" for case in scenarios),
    "total": len(scenarios),
    "scenarios": scenarios,
}, indent=2))
sys.exit(0 if all(case["status"] == "PASS" for case in scenarios) else 1)
