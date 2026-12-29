#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Patrick Gaskin
# SPDX-License-Identifier: GPL-3.0-or-later

import os
import subprocess
import sys
from pathlib import Path

SECRET_NAMES = (
    "ANDROID_KEYSTORE_PASSWORD",
    "ANDROID_KEY_PASSWORD",
    "ANDROID_KEY_ALIAS",
)


def describe(name):
    raw = os.environ.get(name, "")
    return {
        "length": len(raw),
        "bom": "\ufeff" in raw,
        "leading_ws": bool(raw and raw[0].isspace()),
        "trailing_ws": bool(raw and raw[-1].isspace()),
        "whitespace": sum(c.isspace() for c in raw),
        "non_ascii": sum(ord(c) > 127 for c in raw),
    }


def variants():
    raw = {name: os.environ.get(name, "") for name in SECRET_NAMES}
    out = []
    for label, remove_bom, strip in (
        ("clean", True, True),
        ("no_bom", True, False),
        ("strip", False, True),
        ("raw", False, False),
    ):
        vals = {}
        for name, value in raw.items():
            if remove_bom:
                value = value.replace("\ufeff", "")
            if strip:
                value = value.strip()
            vals[name] = value
        if all(vals != existing for _, existing in out):
            out.append((label, vals))
    return out


def run_keytool(args, env):
    return subprocess.run(
        ["keytool", *args],
        env=env,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    ).returncode


def check(path, vals):
    env = os.environ.copy()
    env.update(vals)
    if run_keytool(
        ["-list", "-keystore", str(path), "-storepass:env", "ANDROID_KEYSTORE_PASSWORD"],
        env,
    ) != 0:
        return "store_password_failed"
    if run_keytool(
        [
            "-certreq",
            "-keystore",
            str(path),
            "-storepass:env",
            "ANDROID_KEYSTORE_PASSWORD",
            "-alias",
            vals["ANDROID_KEY_ALIAS"],
            "-keypass:env",
            "ANDROID_KEY_PASSWORD",
        ],
        env,
    ) != 0:
        return "alias_or_key_password_failed"
    return "ok"


def select_variant(path):
    results = []
    selected = None
    for label, vals in variants():
        result = check(path, vals)
        results.append((label, result))
        if result == "ok" and selected is None:
            selected = (label, vals)
    if selected is None:
        print("keystore verification failed", file=sys.stderr)
        for label, result in results:
            print(f"  variant {label}: {result}", file=sys.stderr)
        for name in SECRET_NAMES:
            print(f"  {name}: {describe(name)}", file=sys.stderr)
        raise SystemExit(1)
    return selected, results


def main():
    if len(sys.argv) < 2 or sys.argv[1] not in ("verify", "gradle"):
        print("usage: release_signing.py verify | gradle <args...>", file=sys.stderr)
        return 2
    path = Path(os.environ["RUNNER_TEMP"]) / "release.jks"
    if not path.is_file() or path.stat().st_size == 0:
        print(f"keystore file missing or empty: {path}", file=sys.stderr)
        return 1
    (label, vals), results = select_variant(path)
    print(f"keystore verified with {label} secret normalization")
    for result_label, result in results:
        if result_label != label:
            print(f"  variant {result_label}: {result}")
    if sys.argv[1] == "verify":
        return 0
    env = os.environ.copy()
    env.update(vals)
    return subprocess.call(sys.argv[2:], env=env)


if __name__ == "__main__":
    raise SystemExit(main())
