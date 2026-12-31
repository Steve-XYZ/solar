"""Summarize one build and display profile per invocation, using one log per run."""
import argparse
import collections
import math
import re
import statistics

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("logs", nargs="+", type=argparse.FileType())
args = parser.parse_args()
samples = collections.defaultdict(list)
frames = collections.defaultdict(list)
for log in args.logs:
    text = log.read()
    phases = [(int(t), name) for name, t in re.findall(r"PHASE (\w+) (\d+)", text)]
    if len([p for t, p in phases if p in ("warm", "energy")]) != 1:
        parser.error(f"{log.name} needs one complete timing pass")
    for name, target, draw, queue, ack in re.findall(
            r"SWITCH ([\w-]+) (\d+) (\d+) (\d+) (\d+)", text):
        samples[name].append((int(ack), int(draw), int(queue)))
    for row in re.findall(r"FRAME ([-\d ]+)", text):
        when, *values = map(int, row.split())
        # Frame callbacks may arrive after a mode ends. Join by intended vsync.
        mode = next((name for start, name in reversed(phases) if start <= when), "setup")
        if mode != "setup":
            frames[mode].append(values)

def stats(numbers):
    ordered = sorted(n for n in numbers if n >= 0)
    if not ordered:
        return "n/a"
    p95, p99 = (ordered[math.ceil(q * len(ordered)) - 1] for q in (.95, .99))
    return f"{statistics.median(ordered):g}/{p95}/{p99}"

def columns(rows):
    return "  ".join(stats(col) for col in zip(*rows))

print("milliseconds, median/p95/p99")
print("mode n   dispatch-complete  selected-draw  max-queue")
for mode, rows in samples.items():
    print(mode, len(rows), columns(rows))
print("mode n   total  layout  draw  sync  commands  swap  GPU  >16ms  >700ms  missing")
for mode, rows in frames.items():
    print(mode, len(rows), columns([r[:-1] for r in rows]),
          sum(r[0] > 16 for r in rows), sum(r[0] > 700 for r in rows), sum(r[-1] for r in rows))
