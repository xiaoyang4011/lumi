"""Compile local, reviewed data only. No APK downloads profiles at runtime."""
import hashlib
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "lumi-remotes"))
from check import catalogue, identity, load  # noqa: E402


def generate(profiles, class_name="BundledRemotes"):
    rows = []
    for p in profiles:
        raw = json.dumps(p, sort_keys=True, separators=(",", ":")).encode()
        digest = hashlib.sha256(raw).hexdigest()
        remote = p["remote"]
        values = [p["id"], digest, *identity(p), remote["scanCode"], remote["keyCode"]]
        args = ", ".join(json.dumps(v, ensure_ascii=False) for v in values)
        if p["audio"] != "remote-submix-mixr":
            raise ValueError("unimplemented input route")
        rows.append("        new RemoteProfile(" + args + ", RemoteProfile.Route.REMOTE_MIX),")
    return """// Generated from validated profiles. Keep demo data out of production.
package home.tvprobe;
final class %s {
    static final RemoteProfile[] ALL = {
%s
    };
}
""" % (class_name, "\n".join(rows))


if __name__ == "__main__":
    items = catalogue(ROOT / "lumi-remotes" / "profiles")
    Path(sys.argv[1]).write_text(generate(items), encoding="utf-8")
    if len(sys.argv) == 3 and sys.argv[2] == "--tests":
        demo = load(ROOT / "lumi-remotes" / "examples" / "demo-remote.json")
        path = Path(sys.argv[1]).with_name("FixtureRemotes.java")
        path.write_text(generate([demo], "FixtureRemotes"), encoding="utf-8")
