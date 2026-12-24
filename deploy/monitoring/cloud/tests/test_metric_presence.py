"""Missing mandatory series are incidents even while the exporter stays up."""
import itertools
import json
import os
from pathlib import Path
import subprocess
import unittest

ROOT = Path(__file__).resolve().parents[1]


def idle_series():
    # The public metric contract, independently specified from the alert queries.
    series = {'up{job="api",environment="dev"}': "1+0x10"}

    def add(name, **labels):
        selector = name + '{environment="dev"' + ''.join(
            ',' + key + '="' + value + '"' for key, value in labels.items()) + '}'
        series[selector] = "0+0x10"

    for family in ("process_start_time_seconds", "jvm_memory_used_bytes", "hikaricp_connections"):
        add(family)
    for status, latency in itertools.product(("1xx", "2xx", "3xx", "4xx", "5xx", "other"), ("ordinary", "long_running")):
        add("acttub_http_requests_total", status_class=status, latency_class=latency)
    for feature, route in (("coach", "/v2/coach/start"), ("coach", "/v2/coach/reply"),
                           ("coach", "/v2/coach/start/stream"), ("coach", "/v2/coach/reply/stream")):
        for suffix in ("count", "sum", "max"):
            add("acttub_http_active_seconds_" + suffix, feature=feature, route=route)
    return series


class MetricPresenceTest(unittest.TestCase):
    def evaluate(self, rule, series, expected):
        rules = {r["key"]: r for r in json.loads((ROOT / "rules.json").read_text())}
        expression = rules[rule]["expr"].replace("$env", "dev")
        case = {"evaluation_interval": "1m", "tests": [{
            "interval": "1m",
            "input_series": [{"series": key, "values": value} for key, value in series.items()],
            "promql_expr_test": [{"expr": "(" + expression + ") > bool 0", "eval_time": "3m",
                                  "exp_samples": [{"labels": "{}", "value": expected}]}],
        }]}
        tool = os.environ.get("PROMTOOL", str(ROOT / ".validation/tools/promtool"))
        result = subprocess.run([tool, "test", "rules", "/dev/stdin"], input=json.dumps(case),
                                text=True, capture_output=True, timeout=30)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_http_counter_classes_and_active_routes_are_mandatory_even_when_idle(self):
        self.evaluate("api-metric", idle_series(), 0)
        for missing in (
            'acttub_http_requests_total{environment="dev",status_class="5xx",latency_class="ordinary"}',
            'acttub_http_active_seconds_count{environment="dev",feature="coach",route="/v2/coach/start"}',
            'acttub_http_active_seconds_sum{environment="dev",feature="coach",route="/v2/coach/reply"}',
            'acttub_http_active_seconds_max{environment="dev",feature="coach",route="/v2/coach/start"}',
            'acttub_http_active_seconds_count{environment="dev",feature="coach",route="/v2/coach/reply/stream"}',
        ):
            with self.subTest(missing=missing):
                series = idle_series()
                del series[missing]
                self.evaluate("api-metric", series, 1)


if __name__ == "__main__":
    unittest.main()
