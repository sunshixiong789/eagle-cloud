import unittest

from ha_latency import host_memory, summarize, swap_windows


class HaLatencyTest(unittest.TestCase):
    stages = {"remainingB": {"pairs": 2}}
    log = """DRILL CONTROL blockedQuota=1 independentRead=1
DRILL HTTP control-1-quota A 1000 851 850 400
DRILL HTTP control-1-read A 1100 79 74 200
DRILL HTTP remainingB-1-write A 2000 3203 3110 201
DRILL HTTP remainingB-1-quota A 2001 1290 1283 400
DRILL HTTP remainingB-2-quota A 2500 40 32 400
DRILL HTTP remainingB-2-read A 2501 46 38 200
DRILL SQL 1999 2 1 0 0 0
DRILL SQL 2253 1 6 2 0 151
DRILL SQL 2506 1 4 0 1 0
DRILL SQL 6500 1 104 9 4 211
DRILL SAMPLES 4
DRILL JVM A 6
DRILL JVM B 8
DRILL PAUSE A 2600 38100
DRILL PAUSE A 9000 200000
DRILL PAUSE B 2800 80000"""

    def test_only_overlapping_samples_and_same_node_pauses_explain_spike(self):
        data = summarize(self.log, self.stages)
        self.assertEqual(4, data["verified_requests"])
        self.assertEqual(9, data["max_lock_waiters"])
        result = data["phases"]["remainingB"]
        self.assertEqual("remainingB-1-write", result["longest"])
        self.assertEqual(3203, result["client_ms"])
        self.assertEqual(3110, result["tomcat_ms"])
        self.assertEqual(2, result["nearby_lock_waiters"])
        self.assertEqual(6, result["nearby_db_rtt_ms"])
        self.assertEqual(38100, result["overlapping_safepoint_us"])

    def test_missing_misrouted_or_duplicate_requests_cannot_pass(self):
        for source, target in (("DRILL HTTP remainingB-2-read", "IGNORED"), ("-2-read A", "-2-read B"),
                               ("-2-quota A", "-1-quota A"), ("3110 201", "3110 500"),
                               ("-2-read A", "-2-write A"), ("104 9", "nan 9")):
            with self.subTest(source=source), self.assertRaises(ValueError):
                summarize(self.log.replace(source, target), self.stages)

    def test_missing_control_or_sampling_cannot_pass(self):
        for source, target in (("independentRead=1", "independentRead=0"), ("851 850", "851 599"),
                               ("1100 79", "1800 79"), ("SAMPLES 4", "SAMPLES 3"),
                               ("JVM B 8", "JVM A 8"), ("SQL 2506", "SQL 1010")):
            with self.subTest(source=source), self.assertRaises(ValueError):
                summarize(self.log.replace(source, target), self.stages)

    @staticmethod
    def vm(at, incoming, outgoing):
        return f"{at} " + "0 " * 20 + f"{incoming} {outgoing}"

    def test_cumulative_first_row_of_next_page_is_not_a_giant_swap(self):
        sample = [self.vm(1000, 99000, 100000)]
        sample.extend(self.vm(i * 1000, 2, 3) for i in range(2, 22))
        sample.append(self.vm(22000, 99041, 100065))
        self.assertEqual((21000, 22000, 1, 5), swap_windows("\n".join(sample))[-1])
        with self.assertRaises(ValueError):
            swap_windows("\n".join([*sample[:-1], self.vm(22000, 99040, 100000)]))

    def test_correlate_only_overlapping_memory_windows(self):
        sample = "\n".join([self.vm(1000, 4200, 8400), self.vm(2000, 80, 0), self.vm(4000, 64, 32),
                            self.vm(6000, 8, 0), self.vm(7000, 0, 64)])
        self.assertEqual({"remainingB-1-write", "remainingB-1-quota"}, set(host_memory(self.log, sample)))
        self.assertEqual([(0, 2000, 64, 32), (2000, 4000, 8, 0)],
                         host_memory(self.log, sample)["remainingB-1-write"]["swap_windows"])
        with self.assertRaises(ValueError):
            host_memory(self.log, "\n".join(sample.splitlines()[:3]))
