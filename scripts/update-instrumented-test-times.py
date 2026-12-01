#!/usr/bin/env python3
"""Writes scripts/instrumented-test-times.tsv from CI's instrumented test reports.

    scripts/update-instrumented-test-times.py <run-dir>... > scripts/instrumented-test-times.tsv

Each <run-dir> holds one green CI run's instrumented reports, one folder per
shard as `gh run download <run-id> -p 'instrumented-reports-*' -D <run-dir>`
leaves them (instrumented-reports-api-<level>-shard-<n>/). Give the newest run
first: only the classes it ran are written, so a deleted class drops out, and
it must have run every class its test list names. For
each class and API level it adds up the seconds of the class's tests in each
run and writes the median over the runs, so one slow run moves no class far;
a level with no time for a class is written as 0.
scripts/plan-instrumented-shards.py reads the file.
"""

import glob
import os
import re
import statistics
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict

FOLDER = re.compile(r"instrumented-reports-api-(\d+)-shard-\d+")


def main():
    if len(sys.argv) < 2:
        sys.exit("Usage: update-instrumented-test-times.py <run-dir>...")
    seconds = defaultdict(list)  # (api, class) -> [seconds per run]
    apis, newest = set(), set()
    for run_dir in sys.argv[1:]:
        per_run = defaultdict(float)
        folders = [d for d in sorted(os.listdir(run_dir)) if FOLDER.fullmatch(d)]
        if not folders:
            sys.exit(f"{run_dir}: no instrumented-reports-api-<level>-shard-<n> folders.")
        for folder in folders:
            api = FOLDER.fullmatch(folder).group(1)
            apis.add(api)
            results = os.path.join(run_dir, folder, "outputs", "androidTest-results")
            for path in glob.glob(os.path.join(results, "**", "TEST-*.xml"), recursive=True):
                for case in ET.parse(path).getroot().iter("testcase"):
                    per_run[(api, case.get("classname", ""))] += float(case.get("time") or 0)
        for key, value in per_run.items():
            seconds[key].append(value)
        if run_dir == sys.argv[1]:
            newest = {c for _, c in per_run if c}
            # A shard whose report is missing would leave its classes out.
            listed = set()
            for path in glob.glob(os.path.join(run_dir, "*", "outputs", "androidTest-list", "**", "TEST-*.xml"),
                                  recursive=True):
                listed |= {case.get("classname", "") for case in ET.parse(path).getroot().iter("testcase")}
            if not newest or newest != listed:
                sys.exit(f"{run_dir}: the newest run's results ({len(newest)} classes) do not match its "
                         f"test list ({len(listed)} classes); give a complete green run first.")
    apis = sorted(apis, key=int)
    classes = sorted(newest)
    print("# Seconds each instrumented test class takes on CI's emulators, per API level:")
    print("# the median over green runs of the time its tests took together. It only")
    print("# balances the shards (scripts/plan-instrumented-shards.py); every test runs")
    print("# whatever it says. Refresh it as docs/building.md says, with")
    print("# scripts/update-instrumented-test-times.py.")
    print("\t".join(["class"] + [f"api-{a}" for a in apis]))
    for name in classes:
        cells = [f"{statistics.median(seconds[(a, name)]):.1f}" if seconds.get((a, name)) else "0" for a in apis]
        print("\t".join([name] + cells))


if __name__ == "__main__":
    main()
