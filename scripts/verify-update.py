#!/usr/bin/env python3
"""Check the signed Android update against the actual last distributed APK."""
import os
import re
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path
from typing import NamedTuple


class Package(NamedTuple):
    name: str
    version: int
    certificates: list[str]
    abis: set[str]
    minimum: int


def inspect(path):
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools" / "36.0.0"
    certs = subprocess.check_output(
        [tools / "apksigner", "verify", "--print-certs", path], text=True
    )
    info = subprocess.check_output([tools / "aapt", "dump", "badging", path], text=True)
    package = re.search(r"package: name='([^']+)' versionCode='(\d+)'", info)
    return Package(
        package[1],
        int(package[2]),
        sorted(re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-f]{64})", certs)),
        set(re.findall(r"'([^']+)'", re.search(r"native-code: (.+)", info)[1])),
        int(re.search(r"sdkVersion:'(\d+)'", info)[1]),
    )


def verify_symbols(symbols):
    for method in ("MauiApplication_n_1onCreate", "MauiAppCompatActivity_n_1onCreate"):
        if not re.search(r" T Java_\w+_" + method + r"(?:__\w+)?$", symbols, re.MULTILINE):
            raise ValueError(f"Missing native startup method {method}")


def verify_startup(path, abis):
    # Solar uses static marshal methods in Release. Check the final binary
    # inside the APK, not the build directory, for each shipped architecture.
    with zipfile.ZipFile(path) as apk, tempfile.TemporaryDirectory() as folder:
        for abi in abis:
            library = Path(folder) / "libxamarin-app.so"
            library.write_bytes(apk.read(f"lib/{abi}/libxamarin-app.so"))
            verify_symbols(subprocess.check_output(["nm", "-D", library], text=True))


def verify(previous, candidate):
    if previous.name != "com.stevexyz.solarbmsmonitor" or previous.name != candidate.name:
        raise ValueError("Application ID mismatch")
    if not previous.certificates or previous.certificates != candidate.certificates:
        raise ValueError("Signing certificate mismatch. Recover the original key and keep Solar installed.")
    if previous.version >= candidate.version:
        raise ValueError("Increase ApplicationVersion before distributing the APK")
    if not previous.abis or not previous.abis <= candidate.abis or candidate.minimum > previous.minimum:
        raise ValueError("The APK drops support for previously compatible devices")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit("verify-update.py previous.apk candidate.apk")
    old, new = map(inspect, sys.argv[1:])
    try:
        verify_startup(sys.argv[2], new.abis)
        verify(old, new)
    except ValueError as error:
        sys.exit(str(error))
    print(f"{new.name} {old.version} → {new.version} · SHA-256 {new.certificates}")
