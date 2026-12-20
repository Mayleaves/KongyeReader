"""Verify one or more APKs using the Android SDK in the active build shell."""

import argparse
import os
from pathlib import Path
import subprocess


def verifier_command(apk: Path) -> list[str]:
    sdk = os.getenv("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"]
    tools = Path(sdk) / "build-tools"
    jars = [
        p / "lib" / "apksigner.jar"
        for p in tools.iterdir()
        if all(part.isdecimal() for part in p.name.split("."))
        and (p / "lib" / "apksigner.jar").is_file()
    ]
    if not jars:
        raise FileNotFoundError(f"No stable apksigner in {tools}")
    signer = max(jars, key=lambda p: tuple(map(int, p.parents[1].name.split("."))))
    java = Path(os.environ["JAVA_HOME"]) / "bin" / ("java.exe" if os.name == "nt" else "java")
    # The SDK's bundled Conscrypt loads JNI. Grant access to this JVM only.
    return [
        str(java), "--enable-native-access=ALL-UNNAMED", "-jar", str(signer),
        "verify", "--verbose", "--print-certs", str(apk.resolve(strict=True)),
    ]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path, nargs="+")
    args = parser.parse_args()
    for apk in args.apk:
        print(apk, flush=True)
        subprocess.run(verifier_command(apk), check=True)


if __name__ == "__main__":
    main()
