"""Validate an offline Lumi remote catalogue. Python 3.9+, standard library only."""
import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
# Android SEARCH, ASSIST, VOICE_ASSIST. Navigation, OK, volume and back are never triggers.
VOICE_KEYS = (84, 219, 231)
RESERVED_NAME = "SONY TV VRC 001"
RESERVED_IDS = (0x054C, 0x0EAE)
RESERVED_MODEL = "BRAVIA 4K AE2"


def unique(pairs):
    obj = {}
    for key, value in pairs:
        if key in obj:
            raise ValueError("duplicate field")
        obj[key] = value
    return obj


def fields(obj, names):
    if type(obj) is not dict or set(obj) != set(names.split()):
        raise ValueError("expected exactly " + names)


def number(n, low, high):
    if type(n) is not int or not low <= n <= high:
        raise ValueError(f"expected an integer in {low}..{high}")


def label(value):
    if (type(value) is not str or value.strip() != value or
            not re.fullmatch(r"[\w .()+/-]{1,80}", value) or
            not any(ch.isalnum() for ch in value) or
            re.search(r"\d+\.\d+\.\d+\.\d+|[0-9a-fA-F]{12,}", value)):
        raise ValueError("use the exact public hardware label, without identifiers or wildcards")


def load(path):
    if path.is_symlink() or not path.is_file() or path.stat().st_size > 2048:
        raise ValueError("expected a regular JSON file of at most 2048 bytes")
    item = json.loads(path.read_text(encoding="utf-8"), object_pairs_hook=unique)
    fields(item, "schema id tv remote audio")
    number(item["schema"], 1, 1)
    if (type(item["id"]) is not str or not re.fullmatch(r"[a-z][a-z0-9-]{1,47}", item["id"])
            or path.name != item["id"] + ".json" or item["id"].startswith("builtin-")):
        raise ValueError("use a matching lower-case profile id and file name")
    tv, remote = item["tv"], item["remote"]
    fields(tv, "manufacturer model sdk")
    fields(remote, "name vendorId productId scanCode keyCode")
    for name in (tv["manufacturer"], tv["model"], remote["name"]):
        label(name)
    number(tv["sdk"], 31, 99)
    for name in ("vendorId", "productId", "scanCode"):
        number(remote[name], 1, 65535)
    number(remote["keyCode"], 1, 65535)
    if remote["keyCode"] not in VOICE_KEYS or item["audio"] != "remote-submix-mixr":
        raise ValueError("unsupported key or audio policy")
    if (tv["model"].casefold() == RESERVED_MODEL.casefold() or
            remote["name"].casefold() == RESERVED_NAME.casefold() or
            (remote["vendorId"], remote["productId"]) == RESERVED_IDS):
        raise ValueError("this TV or remote is reserved for the built-in Sony handler")
    return item


def identity(profile):
    tv, remote = profile["tv"], profile["remote"]
    return (tv["manufacturer"], tv["model"], tv["sdk"], remote["name"],
            remote["vendorId"], remote["productId"])


def catalogue(directory):
    if directory.is_symlink() or not directory.is_dir():
        raise ValueError("missing or invalid profiles directory")
    items, seen = [], set()
    for path in sorted(directory.iterdir()):
        if path.name == ".gitkeep" and not path.is_symlink() and path.stat().st_size == 0:
            continue
        try:
            item = load(path)
            if item["id"].startswith("demo-") or item["tv"]["manufacturer"] == "Example":
                raise ValueError("demo fixtures cannot be shipped")
            key = identity(item)
            if key in seen:
                raise ValueError("this TV and remote already have a profile")
            seen.add(key)
            items.append(item)
        except (ValueError, RecursionError) as exc:
            raise ValueError(f"{path.name!r}: {exc}") from exc
    return items


def added_only(changes, prefix=""):
    """When touching hardware, accept a single new data file and no other edits."""
    folder = prefix + "profiles/"
    covered = [(status, path) for status, path in changes
               if path.startswith(folder) and path != folder + ".gitkeep"]
    if covered and (len(changes) != 1 or covered[0][0] != "A" or
                    not re.fullmatch(r"[a-z][a-z0-9-]{1,47}\.json", covered[0][1][len(folder):])):
        raise ValueError("one new profile per PR, without modifying existing files")


def review(base):
    if not re.fullmatch(r"[a-f0-9]{40}", base):
        raise ValueError("expected a base commit SHA")
    prefix = subprocess.check_output(["git", "rev-parse", "--show-prefix"], cwd=ROOT).decode().strip()
    raw = subprocess.check_output(
        ["git", "diff", "--name-status", "--no-renames", "-z", base, "HEAD"], cwd=ROOT)
    tokens = raw.decode().split("\0")
    added_only(list(zip(tokens[0::2], tokens[1::2])), prefix)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", help="also enforce the profile PR policy against a base commit")
    args = parser.parse_args()
    try:
        if args.base:
            review(args.base)
        print(f"Valid community profiles: {len(catalogue(ROOT / 'profiles'))}")
    except (ValueError, OSError) as error:
        sys.exit(str(error))
