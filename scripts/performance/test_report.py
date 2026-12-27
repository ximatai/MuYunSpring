import json
from pathlib import Path
from tempfile import TemporaryDirectory
import subprocess
import sys
import unittest
from report import collect, regressions


class PerformanceReportTest(unittest.TestCase):
    def test_combines_phases_without_double_counting_them_as_methods(self):
        with TemporaryDirectory() as tmp:
            suite = Path(tmp) / "suite.xml"
            suite.write_text("""<testsuite><testcase classname="A" name="slow" time="9"/>
                <testcase classname="A" name="skip" time="0"><skipped/></testcase>
                <system-out>[phase] fixture 4000000000
                [phase] fixture 3000000000</system-out></testsuite>""")
            web = Path(tmp) / "vitest.json"
            web.write_text(json.dumps({"testResults": [{
                "name": "C:\\project\\tests\\a.test.ts", "startTime": 100, "endTime": 800,
                "assertionResults": [{"fullName": "role A", "status": "passed"}],
            }]}))
            data = collect([suite, web])
            self.assertEqual(data["counts"], {"passed": 2, "skipped": 1})
            self.assertEqual(data["seconds"], {"A.slow": 9, "A.skip": 0, "tests/a.test.ts": .7})
            self.assertEqual(data["phases"], {"fixture": 7})

    def test_requires_both_absolute_and_relative_increase(self):
        old = {"large": 100, "small": 1, "slow": 4}
        new = {"large": 105, "small": 2, "slow": 6, "new": 10}
        self.assertEqual(list(regressions(new, old, 2, 1.3)), [("slow", 4, 6)])

    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.baseline = self.root / "baseline.json"

    def write_cases(self, engine, cases, filename="tests/iam.test.ts"):
        if engine == "junit":
            result = self.root / "suite.xml"
            rows = "".join(
                f'<testcase classname="Role" name="{name}" time="1">'
                + ("" if status == "passed" else f"<{status}/>") + "</testcase>"
                for name, status in cases)
            result.write_text(f"<testsuite>{rows}</testsuite>")
        else:
            result = self.root / "vitest.json"
            result.write_text(json.dumps({"testResults": [{
                "name": filename, "startTime": 0, "endTime": 100,
                "assertionResults": [{"fullName": name, "status": status} for name, status in cases],
            }]}))
        return result

    def compare(self, result, expected, strict=True):
        command = [sys.executable, "-B", str(Path(__file__).with_name("report.py")),
                   str(result), "--compare", str(self.baseline)]
        run = subprocess.run(command + (["--fail"] if strict else []), capture_output=True, text=True)
        self.assertEqual(run.returncode, expected, run.stderr + run.stdout)
        return run.stdout

    def test_strict_comparison_checks_names_status_and_multiplicity(self):
        a, b = ("role A", "passed"), ("role B", "passed")
        for engine in ("junit", "vitest"):
            for before, after in [
                ([a], [b]),
                ([a, ("role B", "skipped")], [("role A", "skipped"), b]),
                ([a, a, b], [a, b, b]),
            ]:
                with self.subTest(engine=engine, before=before):
                    original = collect([self.write_cases(engine, before)])
                    self.baseline.write_text(json.dumps(original))
                    result = self.write_cases(engine, after)
                    self.assertEqual(original["counts"], collect([result])["counts"])
                    self.assertIn(engine + ":", self.compare(result, 1))
                    self.compare(self.write_cases(engine, reversed(before)), 0)

    def test_vitest_paths_and_fallback_names(self):
        result = self.write_cases("vitest", [("role A", "passed")])
        original = collect([result])
        self.assertEqual(original["seconds"], {"tests/iam.test.ts": .1})
        for filename in ("./tests/iam.test.ts", "/other/muyun-web/tests/iam.test.ts",
                         r"C:\project\tests\iam.test.ts"):
            result = self.write_cases("vitest", [], filename)
            report = json.loads(result.read_text())
            case = {"ancestorTitles": ["role"], "title": "A", "status": "passed"}
            report["testResults"][0]["assertionResults"].append(case)
            result.write_text(json.dumps(report))
            self.assertEqual(collect([result]), original)
            del case["title"]
            result.write_text(json.dumps(report))
            with self.assertRaisesRegex(ValueError, "Missing Vitest case name"):
                collect([result])

    def test_nested_tests_directories_retain_file_identity(self):
        cases = [("same", "passed")]
        first = collect([self.write_cases("vitest", cases, "/tests/work/muyun-web/tests/a/tests/x.ts")])
        second = collect([self.write_cases("vitest", cases, "tests/b/tests/x.ts")])
        self.assertIn("tests/a/tests/x.ts", first["seconds"])
        self.assertNotEqual(first["inventory"], second["inventory"])

    def test_legacy_baseline_warns_and_still_compares_timings(self):
        result = self.write_cases("junit", [("slow", "passed")])
        old = collect([result])
        del old["inventory"]
        self.baseline.write_text(json.dumps(old))
        self.assertIn("--save", self.compare(result, 1))
        result.write_text(result.read_text().replace('time="1"', 'time="4"'))
        self.assertIn("Regression", self.compare(result, 0, strict=False))
