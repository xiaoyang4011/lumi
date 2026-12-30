"""Run with python3 test_check.py. Fixtures never enter profiles/."""
import json
import tempfile
import unittest
from pathlib import Path

import check


class CatalogueTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.folder = Path(temp.name)
        self.item = check.load(check.ROOT / "examples/demo-remote.json")
        self.item["id"] = "sample-a"
        self.item["tv"]["manufacturer"] = "Sample"
        self.path = self.folder / "sample-a.json"

    def write(self, path=None):
        (path or self.path).write_text(json.dumps(self.item), encoding="utf-8")

    def test_empty_and_valid(self):
        self.assertEqual([], check.catalogue(self.folder))
        self.write()
        self.assertEqual([self.item], check.catalogue(self.folder))

    def test_reserved_matchers_and_invalid_fields(self):
        for group, value in [
            ("tv", {"model": "BRAVIA 4K AE2"}),
            ("tv", {"manufacturer": "Sample*"}),
            ("tv", {"sdk": 30}),
            ("remote", {"name": "SONY TV VRC 001"}),
            ("remote", {"vendorId": 0x054c, "productId": 0x0eae}),
            ("remote", {"keyCode": 23}),
            ("remote", {"keyCode": 4}),
            ("remote", {"keyCode": 3}),
            ("remote", {"keyCode": 24}),
            ("remote", {"scanCode": 0}),
            ("remote", {"vendorId": True}),
            ("remote", {"productId": -1}),
            ("remote", {"name": "bad\ntext"}),
            ("remote", {"name": '"; throw new Error(); //'}),
            ("remote", {"name": ":".join(["AA"] * 6)}),
            ("remote", {"name": ".".join(["123"] * 4)}),
            ("remote", {"autoEnable": True}),
            ("", {"audio": "builtin-mic"}),
            ("", {"audio": "bluetooth"}),
            ("", {"activation": "automatic"}),
            ("", {"schema": 2}),
            ("", {"id": "renamed"}),
        ]:
            with self.subTest(group=group, value=value), self.assertRaises(ValueError):
                target = self.item[group] if group else self.item
                old = target.copy()
                try:
                    target.update(value)
                    self.write()
                    check.catalogue(self.folder)
                finally:
                    target.clear()
                    target.update(old)

    def test_duplicate_hardware_even_with_different_keys(self):
        self.write()
        self.item["id"] = "sample-b"
        self.item["remote"]["scanCode"] += 1
        self.write(self.folder / "sample-b.json")
        with self.assertRaisesRegex(ValueError, "already"):
            check.catalogue(self.folder)

    def test_duplicate_json_key(self):
        self.path.write_text('{"schema": 1,' + json.dumps(self.item)[1:], encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "duplicate"):
            check.catalogue(self.folder)

    def test_example_cannot_ship(self):
        path = check.ROOT / "examples/demo-remote.json"
        (self.folder / path.name).write_bytes(path.read_bytes())
        with self.assertRaisesRegex(ValueError, "demo"):
            check.catalogue(self.folder)

    def test_no_symlinks_or_large_files(self):
        self.path.write_bytes(b" " * 2049)
        with self.assertRaisesRegex(ValueError, "regular"):
            check.catalogue(self.folder)
        self.path.unlink()
        self.path.symlink_to(check.ROOT / "examples/demo-remote.json")
        with self.assertRaisesRegex(ValueError, "regular"):
            check.catalogue(self.folder)

    def test_profile_changes_are_additive(self):
        for prefix in ("", "lumi-remotes/"):
            filename = prefix + "profiles/sample-a.json"
            check.added_only([("A",filename)],prefix)
            check.added_only([("M","README.md")],prefix)
            for changes in [[("D",filename)], [("M",filename)], [("A",filename),("M","check.py")],
                            [("A",filename),("A",prefix+"profiles/sample-b.json")]]:
                with self.subTest(changes=changes), self.assertRaises(ValueError):
                    check.added_only(changes,prefix)


if __name__ == "__main__":
    unittest.main()
