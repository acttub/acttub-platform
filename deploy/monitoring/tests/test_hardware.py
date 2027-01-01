"""Hardware sensors: hwmon temperatures from node, NVMe SMART from one narrowly privileged collector."""
import json
from pathlib import Path
import re
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import manage


class HardwareCollectorTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.work = Path(work.name)
        self.state = self.work / "state"
        config = json.loads((manage.ROOT / "config.example.json").read_text())
        config.pop("logs")
        config.update(project="monitor-hardware", retention_size="1GB", pdc_cluster="test", grafana_id="1")
        config["environments"] = {"dev": config["environments"]["dev"]}
        self.config = config
        self.secrets = self.work / "secrets"
        self.secrets.mkdir(mode=0o700)
        for name in ("dev-token", "pdc-token"):
            (self.secrets / name).write_text("secret-NEVER-PRINT-" + name)
            (self.secrets / name).chmod(0o600)

    def render(self, version):
        (self.work / "config.json").write_text(json.dumps(self.config))
        args = SimpleNamespace(config=self.work / "config.json", secrets_dir=self.secrets, state_dir=self.state)
        manage.render(args, self.state / "releases" / version)
        return self.state / "releases" / version

    def test_rendered_release_reads_temperatures_and_only_the_configured_nvme_node(self):
        release = self.render("v1")
        model = manage.validate(release)
        self.assertIn("--collector.hwmon", model["services"]["node"]["command"])
        smart = model["services"]["smartctl"]
        self.assertEqual(set(smart["networks"]), {"collectors"})
        self.assertEqual(sorted(smart["cap_add"]), ["SYS_ADMIN", "SYS_RAWIO"])
        self.assertEqual(smart["cap_drop"], ["ALL"])
        self.assertFalse(smart.get("privileged") or smart.get("ports") or smart.get("volumes"))
        self.assertTrue(smart["read_only"])
        self.assertEqual([(d["source"], d["target"]) for d in smart["devices"]], [("/dev/nvme0", "/dev/nvme0")])
        self.assertEqual(smart["command"], ["--smartctl.device=/dev/nvme0", "--web.listen-address=:9633"])
        jobs = {job["job_name"]: job for job in json.loads((release / "prometheus/prometheus.json").read_text())["scrape_configs"]}
        self.assertEqual(jobs["smartctl"]["static_configs"], [{"targets": ["smartctl:9633"], "labels": {"environment": "shared"}}])

    def test_wider_privilege_or_another_device_is_refused(self):
        release = self.render("v1")
        model = manage.validate(release)
        changes = {
            "privileged": lambda m: m["services"]["smartctl"].update(privileged=True),
            "extra capability": lambda m: m["services"]["smartctl"]["cap_add"].append("SYS_PTRACE"),
            "capability elsewhere": lambda m: m["services"]["node"].update(cap_add=["SYS_RAWIO"]),
            "device elsewhere": lambda m: m["services"]["node"].update(
                devices=[{"source": "/dev/nvme0", "target": "/dev/nvme0", "permissions": "rwm"}]),
            "other device": lambda m: m["services"]["smartctl"]["devices"].append(
                {"source": "/dev/sda", "target": "/dev/sda", "permissions": "rwm"}),
            "whole /dev": lambda m: m["services"]["smartctl"].update(
                volumes=[{"type": "bind", "source": "/dev", "target": "/dev", "read_only": True}]),
            "device scan": lambda m: m["services"]["smartctl"].update(command=["--smartctl.scan", "--web.listen-address=:9633"]),
            "app network": lambda m: m["services"]["smartctl"]["networks"].update(dev_scrape=None),
            "missing collector": lambda m: m["services"].pop("smartctl"),
        }
        for name, change in changes.items():
            altered = json.loads(json.dumps(model))
            change(altered)
            with self.subTest(change=name), patch.object(manage, "run", return_value=json.dumps(altered)), \
                    self.assertRaises(manage.ConfigError):
                manage.validate(release)

    def test_new_render_requires_a_device_node(self):
        for number, value in enumerate((None, "", "nvme0", "/dev/../etc/passwd", "/dev/nvme0;scsi", "/dev/disk/by-id/x", 0)):
            self.config["smart_device"] = value
            if value is None:
                del self.config["smart_device"]
            with self.subTest(value=value), self.assertRaisesRegex(manage.ConfigError, "smart_device"):
                self.render("bad-" + str(number))

    def test_release_rendered_before_the_smart_collector_still_validates_applies_and_verifies(self):
        release = self.render("old")
        for name in ("config.json", "compose.yml", "compose.env", "prometheus/prometheus.json"):
            (release / name).chmod(0o644)
        config = json.loads((release / "config.json").read_text())
        del config["smart_device"]
        (release / "config.json").write_text(json.dumps(config))
        compose = (release / "compose.yml").read_text()
        (release / "compose.yml").write_text(re.sub(r"\n  smartctl:\n.*?\n\n", "\n", compose, count=1, flags=re.S))
        env = (release / "compose.env").read_text().splitlines()
        (release / "compose.env").write_text("\n".join(line for line in env if not line.startswith("SMART_DEVICE=")) + "\n")
        model = manage.validate(release)
        self.assertNotIn("smartctl", model["services"])
        args = SimpleNamespace(state_dir=self.state, without_pdc=True, command="apply")
        running = "prometheus running healthy\nnode running\ndb-health running healthy\nbackup-exporter running healthy\n"
        with patch.object(manage, "check", return_value=model), patch.object(manage, "run", return_value=running) as run:
            manage.apply(args, release)
        self.assertNotIn("smartctl", run.call_args_list[-2].args[0])
        up = [{"metric": {"job": job, "environment": env}, "value": [0, "1"]}
              for job, env in [("api", "dev"), ("db-health", ""), ("backup", ""), ("node", "shared"), ("prometheus", "shared")]]

        def query(_release, expression):
            if expression == "up":
                return {"result": up}
            if expression.startswith("acttub_"):
                return {"result": [{"metric": {"environment": "dev"}, "value": [0, "1"]}]}
            return {"result": [{"value": [0, "1"]}]}

        with patch.object(manage, "validate"), patch.object(manage, "query", side_effect=query):
            manage.verify(release)


if __name__ == "__main__":
    unittest.main()
