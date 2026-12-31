"""Synthetic Android 15 FrameTimeline wire data. Run python3 native/qa/install/test_present.py."""
import unittest
from present import match, timeline


def varint(n):
    return bytes([n]) if n < 128 else bytes([128 | (n & 127)]) + varint(n >> 7)


def field(key, value):
    if isinstance(value, bytes):
        return varint(key * 8 + 2) + varint(len(value)) + value
    return varint(key * 8) + varint(value)


def event(kind, time, data, clock=6):
    message = b"".join(field(k, v) for k, v in data.items())
    return field(1, field(8, time) + field(58, clock) + field(76, field(kind, message)))


class PresentationTest(unittest.TestCase):
    def setUp(self):
        self.surface = event(4, 101, {1: 80, 2: 223, 3: 331, 4: 700, 6: 2, 11: 1})
        self.display = event(2, 112, {1: 81, 2: 331, 4: 2})
        self.finish = event(5, 190, {1: 81})

    def result(self, wire):
        return match(timeline(wire), 700, 223, 100)

    def test_display_end_is_distinct_from_application_completion(self):
        buffer_end = event(5, 140, {1: 80})
        self.assertEqual(190, self.result(self.surface + self.display + buffer_end + self.finish))
        self.assertEqual("no-valid-present-fence", self.result(self.surface + self.display + buffer_end))

    def test_duplicate_missing_stale_or_wrong_clock_never_match(self):
        prefix = self.surface + self.display
        for end in (b"", self.finish * 2, event(5, 95, {1: 81}), event(5, 190, {1: 81}, 3)):
            self.assertEqual("no-valid-present-fence", self.result(prefix + end))
        self.assertEqual("no-unique-app-buffer", self.result(self.surface + prefix + self.finish))
        self.assertEqual("no-unique-display", self.result(self.surface + self.finish))

    def test_dropped_frame_and_cpu_fallback_are_not_presentations(self):
        for status, mask, expected in ((4, 0, "dropped-or-unknown-display"),
                                       (2, 264, "invalid-fence-fallback"), (2, 8, 190)):
            display = event(2, 112, {1: 81, 2: 331, 4: status, 7: mask})
            self.assertEqual(expected, self.result(self.surface + display + self.finish))

    def test_truncated_packet_fails(self):
        with self.assertRaises(ValueError):
            timeline(self.surface[:-1])


if __name__ == "__main__":
    unittest.main()
