"""Exact Android 15 FrameTimeline joins, no inferred timestamps.

Wire fields from AOSP android-15.0.0_r1 external/perfetto/protos/perfetto/trace/
trace_packet.proto and android/frame_timeline_event.proto.
SurfaceFlinger emits the display's actual end at the present fence in BOOTTIME.
The app surface end is a completion timestamp and must not substitute for it.
"""
import argparse
import collections
import re
from pathlib import Path


def fields(data):
    pos = 0

    def varint():
        nonlocal pos
        n = 0
        for shift in range(0, 70, 7):
            if pos >= len(data):
                raise ValueError("truncated varint")
            byte = data[pos]
            pos += 1
            n |= (byte & 127) << shift
            if byte < 128:
                return n
        raise ValueError("overlong varint")

    while pos < len(data):
        tag = varint()
        num, wire = tag >> 3, tag & 7
        if not num or wire not in (0, 1, 2, 5):
            raise ValueError("unsupported protobuf field")
        if wire == 0:
            yield num, varint()
        else:
            size = varint() if wire == 2 else (8 if wire == 1 else 4)
            if size > len(data) - pos:
                raise ValueError("truncated protobuf")
            yield num, data[pos:pos+size]
            pos += size


def timeline(trace):
    surfaces = collections.defaultdict(list)
    displays = collections.defaultdict(list)
    ends = collections.defaultdict(list)
    for field, packet in fields(trace):
        if field != 1:
            continue
        p = dict(fields(packet))
        if 76 not in p or p.get(58) != 6 or 8 not in p:
            continue  # Android 15 uses BUILTIN_CLOCK_BOOTTIME.
        for kind, data in fields(p[76]):
            event = dict(fields(data))
            if kind == 2:  # ActualDisplayFrameStart
                displays[event[2]].append((event, p[8]))
            elif kind == 4 and event.get(11) == 1:  # ActualSurfaceFrameStart / buffer
                surfaces[event[4], event[2]].append(event)
            elif kind == 5:
                ends[event[1]].append(p[8])
    return surfaces, displays, ends


def match(index, pid, token, start):
    surfaces, displays, ends = index
    frames = surfaces[pid, token]
    if token <= 0 or len(frames) != 1:
        return "no-unique-app-buffer"
    app = frames[0]
    if app.get(6) not in (1, 2, 3) or app.get(9, 0) & 1024:
        return "dropped-or-unknown-app"
    linked = displays[app[3]]
    if not app[3] or len(linked) != 1:
        return "no-unique-display"
    display, begin = linked[0]
    # Android 15 FrameTimeline.cpp DisplayFrame::classifyJank substitutes the
    # composition end for an invalid present fence and flags UNKNOWN | DISPLAY_HAL.
    invalid_fence = 256 | 8
    if (display.get(7, 0) & invalid_fence) == invalid_fence:
        return "invalid-fence-fallback"
    if display.get(4) not in (1, 2, 3) or display.get(7, 0) & 1024:
        return "dropped-or-unknown-display"
    times = ends[display[1]]
    if len(times) != 1 or not max(begin, start) <= times[0] < start + 120_000_000_000:
        return "no-valid-present-fence"
    return times[0]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("trace", type=Path)
    parser.add_argument("log", type=Path)
    args = parser.parse_args()
    index = timeline(args.trace.read_bytes())
    # adb logcat -v threadtime includes the instrumentation target PID, then TID.
    markers = re.findall(r"\b(\d+)\s+\d+\s+I\s+SolarTabs\s*:\s+PRESENT (\S+) (-?\d+) (\d+)",
                         args.log.read_text())
    if not markers:
        parser.error("no SolarTabs PRESENT markers with PID in threadtime log")
    matched = 0
    for pid, label, token, start in markers:
        end = match(index, int(pid), int(token), int(start))
        if isinstance(end, str):
            print(f"NO_PRESENT {label} app={token} {end}")
        else:
            matched += 1
            print(f"PRESENTED {label} app={token} boot_ns={end} ms={(end-int(start))/1e6:.3f}")
    print(f"SurfaceFlinger matched {matched}/{len(markers)} markers")


if __name__ == "__main__":
    main()
