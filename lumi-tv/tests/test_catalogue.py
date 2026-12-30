"""Exercise the offline build on synthetic profiles without touching real devices."""
import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest

ROOT = Path(__file__).resolve().parents[2]
TOOLS = ROOT / "lumi-tv" / "tools"
sys.path.insert(0, str(TOOLS))
from compile_remotes import generate
from check import catalogue


class CatalogueBuild(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.temp = Path(tmp.name)
        self.example = json.loads((ROOT / "lumi-remotes/examples/demo-remote.json").read_text())
        self.example["tv"]["manufacturer"] = "Sample"
        self.example["id"] = "sample-a"

    def write_profile(self):
        (self.temp / (self.example["id"] + ".json")).write_text(json.dumps(self.example))

    def test_stable_digest_binds_the_confirmed_key(self):
        self.write_profile()
        original = generate(catalogue(self.temp))
        self.assertIn('"sample-a"', original)
        self.assertIn("582, 231, RemoteProfile.Route.REMOTE_MIX", original)
        self.example = dict(reversed(list(self.example.items())))
        self.write_profile()
        self.assertEqual(original, generate(catalogue(self.temp)))
        self.example["remote"]["scanCode"] = 583
        self.write_profile()
        updated = generate(catalogue(self.temp))
        self.assertNotEqual(original, updated.replace("583, 231,", "582, 231,"))

    def test_reserved_sony_cannot_reach_generator(self):
        self.example["tv"]["model"] = "BRAVIA 4K AE2"
        self.write_profile()
        with self.assertRaises(ValueError):
            catalogue(self.temp)

    def test_demo_is_only_in_explicit_test_output(self):
        output = self.temp / "BundledRemotes.java"
        fixture = self.temp / "FixtureRemotes.java"
        command = [sys.executable, str(TOOLS / "compile_remotes.py"), str(output)]
        subprocess.run(command, cwd=self.temp, check=True)
        production = output.read_text()
        self.assertNotIn('"demo-remote"', production)
        self.assertFalse(fixture.exists())
        subprocess.run(command + ["--tests"], cwd=self.temp, check=True)
        self.assertEqual(production, output.read_text())
        self.assertIn('"demo-remote"', fixture.read_text())


if __name__ == "__main__":
    unittest.main()
