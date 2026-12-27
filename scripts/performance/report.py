"""Compare Gradle JUnit XML and/or Vitest JSON from completed, equivalent verification runs."""
import argparse
import json
from collections import Counter, defaultdict
from hashlib import sha256
from pathlib import Path
import re
import xml.etree.ElementTree as ET


def collect(files):
    times, phases, counts = Counter(), Counter(), Counter()
    cases = defaultdict(list)
    for path in files:
        if path.suffix == ".xml":
            suite = ET.parse(path).getroot()
            for case in suite.findall("testcase"):
                status = next((s for s in ("skipped", "failure", "error") if case.find(s) is not None), "passed")
                counts[status] += 1
                classname, name = case.attrib["classname"], case.attrib["name"]
                cases["junit:" + classname].append((name, status))
                key = classname + "." + name
                times[key] += float(case.attrib["time"])
            for phase, nanos in re.findall(r"\[phase] ([\w.-]+) (\d+)", suite.findtext("system-out", "")):
                phases[phase] += int(nanos) / 1e9
        else:
            report = json.loads(path.read_text())
            for file in report["testResults"]:
                key = Path(file["name"].replace("\\", "/")).as_posix()
                if not key.startswith("tests/") and "/tests/" in key:
                    root = "/muyun-web/tests/" if "/muyun-web/tests/" in key else "/tests/"
                    key = "tests/" + key.partition(root)[2]
                times[key] += (file["endTime"] - file["startTime"]) / 1000
                for test in file["assertionResults"]:
                    name = test.get("fullName")
                    if not name:
                        if not test.get("title"):
                            raise ValueError(f"Missing Vitest case name in {key}")
                        name = " ".join([*test.get("ancestorTitles", []), test["title"]])
                    cases["vitest:" + key].append((name, test["status"]))
                    counts[test["status"]] += 1
    # Sorting keeps repeated cases but ignores execution order and timing.
    inventory = {group: sha256(json.dumps(sorted(items)).encode()).hexdigest()
                 for group, items in cases.items()}
    return {"counts": dict(counts), "seconds": dict(times), "phases": dict(phases),
            "inventory": inventory}


def regressions(current, previous, seconds, ratio):
    for key, value in current.items():
        if key in previous and value - previous[key] >= seconds and value > previous[key] * ratio:
            yield key, previous[key], value


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("files", nargs="*", type=Path, help="Defaults to all current backend XML reports")
    parser.add_argument("--save", type=Path)
    parser.add_argument("--compare", type=Path)
    parser.add_argument("--fail", action="store_true", help="Fail on regression or changed test inventory")
    args = parser.parse_args()
    if args.fail and not args.compare:
        parser.error("--fail requires --compare")
    try:
        data = collect(args.files or Path(".").glob("muyun-*/build/test-results/*/TEST-*.xml"))
    except ValueError as error:
        parser.error(str(error))
    if not data["seconds"]:
        parser.error("No test results")
    print("Counts", data["counts"], "inclusive phase seconds", data["phases"])
    for key, value in Counter(data["seconds"]).most_common(15):
        print(f"{value:8.3f}s {key}")
    failed = False
    if args.compare:
        old = json.loads(args.compare.read_text())
        if "inventory" not in old:
            print("Legacy baseline lacks case outcomes. Regenerate with --save to verify coverage.")
            failed = True
        elif old["inventory"] != data["inventory"]:
            groups = old["inventory"].keys() | data["inventory"].keys()
            changed = sorted(g for g in groups if old["inventory"].get(g) != data["inventory"].get(g))
            print(f"Changed cases or outcomes in {len(changed)} group(s):", *changed[:5])
            failed = True
        elif old["counts"] != data["counts"] or old["seconds"].keys() != data["seconds"].keys():
            print("Inventory or outcomes changed; check coverage before interpreting deltas.")
            failed = True
        for key, before, after in regressions(data["seconds"], old["seconds"], 2, 1.3):
            print(f"Regression {before:.3f}s -> {after:.3f}s {key}")
            failed = True
    if args.save:
        args.save.write_text(json.dumps(data, indent=2, sort_keys=True))
    if args.fail and failed:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
