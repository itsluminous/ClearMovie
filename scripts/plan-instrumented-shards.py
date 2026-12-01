#!/usr/bin/env python3
"""Plans which instrumented test classes each CI shard runs, by their run time.

    scripts/plan-instrumented-shards.py <shard-count> <api-level> <shard>

Prints one line for scripts/ci-instrumented-shard.sh: the runner argument
(`class` or `notClass`), a tab, and its comma-separated class names. Errors
and warnings go to stderr.

The plan comes from scripts/instrumented-test-times.tsv, the seconds each
class took on CI's emulators (scripts/update-instrumented-test-times.py
writes it from a run's reports). The slowest class goes first, each to the
shard with the least time so far (an empty shard first), so the shards end
about even. Shards 1 to count-1 run `class=` their own classes. The last shard
runs `notClass=` every class planned for the others: its own classes and every
class the file does not name, such as a new test class. So each test runs in
exactly one shard whatever the file says, and a stale file only makes the
shards less even.

A class in the file that no androidTest source declares any more (deleted,
renamed, moved to another package or made abstract) is left out of the plan
with a warning, so the last shard picks up whatever replaced it and CI never
asks the runner for a class that is gone. The last shard starts with a reserve
of time for such classes and new ones. Only the committed files decide the
plan, so every shard and the instrumented job's check
(scripts/check-instrumented-shards.py) compute the same one.
"""

import glob
import math
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TIMES = os.path.join(ROOT, "scripts", "instrumented-test-times.tsv")
SOURCES = [os.path.join(ROOT, "app", "src", "androidTest", d) for d in ("kotlin", "java")]
# Shard 1 also lists every test before its run (scripts/ci-instrumented-shard.sh).
LISTING_SECONDS = 45.0
# The last shard also runs every class the file does not name yet.
NEW_CLASS_RESERVE_SECONDS = 60.0
CLASS_NAME = re.compile(r"[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z_][A-Za-z0-9_]*)+")
PACKAGE = re.compile(r"^package\s+([A-Za-z_][A-Za-z0-9_.]*)", re.M)
# A top-level class a test runner can load: written at the start of a line,
# after any annotations and modifiers, never abstract.
DECLARATION = re.compile(
    r"^(?:@[A-Za-z_][A-Za-z0-9_.:]*(?:\([^)\n]*\))?\s+)*"
    r"(?:(?:public|internal|open|final|data|private)\s+)*class\s+([A-Za-z_][A-Za-z0-9_]*)",
    re.M,
)
COMMENTS = re.compile(r"/\*.*?\*/|//[^\n]*", re.S)


class PlanError(Exception):
    pass


def declared_classes():
    """The full names of the top-level classes the androidTest sources declare."""
    names = set()
    for root in SOURCES:
        for path in glob.glob(os.path.join(root, "**", "*.kt"), recursive=True) + \
                glob.glob(os.path.join(root, "**", "*.java"), recursive=True):
            with open(path, encoding="utf-8-sig") as source:
                text = COMMENTS.sub("", source.read())
            package = PACKAGE.search(text)
            prefix = package.group(1) + "." if package else ""
            names.update(prefix + c for c in DECLARATION.findall(text))
    return names


def read_times(api, path=TIMES):
    """{class: seconds} for this API level, and the warnings to print."""
    warnings, times, column = [], {}, None
    declared = declared_classes()
    with open(path, encoding="utf-8-sig") as lines:
        for number, line in enumerate(lines, 1):
            line = line.rstrip("\r\n")
            if not line.strip() or line.startswith("#"):
                continue
            cells = line.split("\t")
            if column is None:
                if cells[0] != "class" or len(cells) < 2:
                    raise PlanError(f"{path}:{number}: expected the header 'class<TAB>api-<level>...'.")
                header = cells[1:]
                column = header.index(f"api-{api}") if f"api-{api}" in header else -1
                if column < 0:
                    warnings.append(f"{path} has no api-{api} column; planning with each class's slowest level.")
                width = len(cells)
                continue
            if len(cells) != width:
                raise PlanError(f"{path}:{number}: expected {width} tab-separated cells, found {len(cells)}.")
            name = cells[0]
            if "$" in name and CLASS_NAME.fullmatch(name.replace("$", "_")):
                # The device's shell would expand "$Inner" in the runner's
                # arguments, so a nested class runs in the last shard instead.
                warnings.append(f"{name} is a nested class; the last shard runs it.")
                continue
            if not CLASS_NAME.fullmatch(name):
                raise PlanError(f"{path}:{number}: {name!r} is not a test class name.")
            if name in times:
                raise PlanError(f"{path}:{number}: {name} is named twice.")
            try:
                seconds = [float(c) for c in cells[1:]]
            except ValueError:
                raise PlanError(f"{path}:{number}: the seconds must be numbers.") from None
            if any(s < 0 or not math.isfinite(s) for s in seconds):
                raise PlanError(f"{path}:{number}: the seconds must be numbers of at least 0.")
            if name not in declared:
                warnings.append(f"{name} is in {os.path.basename(path)} but no androidTest source declares it; "
                                "the last shard runs whatever replaced it.")
                continue
            times[name] = seconds[column] if column >= 0 else max(seconds)
    if column is None:
        raise PlanError(f"{path} has no header line.")
    return times, warnings


def plan(count, api, path=TIMES):
    """[classes of shard 1, ..., classes of shard count] and the warnings."""
    if count < 2:
        raise PlanError(f"The shard count must be at least 2, not {count}.")
    times, warnings = read_times(api, path)
    loads = [0.0] * count
    loads[0] = LISTING_SECONDS
    loads[-1] = NEW_CLASS_RESERVE_SECONDS
    shards = [[] for _ in range(count)]
    for name, seconds in sorted(times.items(), key=lambda kv: (-kv[1], kv[0])):
        # Fill every shard first, so a head start never leaves a shard empty.
        open_shards = [i for i in range(count) if not shards[i]] or range(count)
        i = min(open_shards, key=lambda j: (loads[j], j))
        loads[i] += seconds
        shards[i].append(name)
    # An empty class= would make the runner run every test, so never pass one.
    for n, classes in enumerate(shards[:-1], 1):
        if not classes:
            raise PlanError(f"Shard {n} of {count} has no class to run: "
                            f"{os.path.basename(path)} names too few classes for {count} shards.")
    return [sorted(s) for s in shards], warnings


def runner_argument(shards, shard):
    """('class' or 'notClass', [classes]) for one 1-based shard."""
    if shard < len(shards):
        return "class", shards[shard - 1]
    return "notClass", sorted(c for s in shards[:-1] for c in s)


def main():
    if len(sys.argv) != 4 or not all(a.isdigit() for a in sys.argv[1:]):
        print("::error::Usage: plan-instrumented-shards.py <shard-count> <api-level> <shard>", file=sys.stderr)
        sys.exit(2)
    count, api, shard = int(sys.argv[1]), sys.argv[2], int(sys.argv[3])
    if not 1 <= shard <= count:
        print(f"::error::Shard {shard} is not 1..{count}.", file=sys.stderr)
        sys.exit(2)
    try:
        shards, warnings = plan(count, api)
    except (PlanError, OSError) as error:
        print(f"::error::{error}", file=sys.stderr)
        sys.exit(1)
    for warning in warnings:
        print(f"::warning::{warning}", file=sys.stderr)
    kind, classes = runner_argument(shards, shard)
    print(f"{kind}\t{','.join(classes)}")


if __name__ == "__main__":
    main()
