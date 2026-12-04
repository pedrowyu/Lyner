#!/usr/bin/env python3
"""Create or reuse the private Lyner release key, outside the repository."""
import argparse
import base64
import getpass
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

REPO = "pedrowyu/Lyner"
ALIAS = "lyner"
KEYSTORE = Path.home() / "lyner-signing" / "lyner-release.jks"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--upload", action="store_true",
                        help="Set the four release secrets in " + REPO)
    args = parser.parse_args()
    if not shutil.which("keytool"):
        sys.exit("Install a Java JDK first (keytool is required).")
    if args.upload:
        if not shutil.which("gh"):
            sys.exit("Install GitHub CLI (gh) first.")
        subprocess.run(["gh", "auth", "status"], check=True)
    if not sys.stdin.isatty():
        sys.exit("Use an interactive terminal to enter the password privately.")
    exists = KEYSTORE.exists()
    password = getpass.getpass("Existing key password: " if exists else "New key password (16+ printable ASCII characters): ")
    if not exists:
        if len(password) < 16 or any(not 33 <= ord(c) <= 126 for c in password):
            sys.exit("Choose at least 16 printable ASCII characters, without spaces.")
        if password != getpass.getpass("Repeat password: "):
            sys.exit("Passwords do not match.")
    env = dict(os.environ, LYNER_SIGNING_PASSWORD=password)
    flags = ["-storepass:env", "LYNER_SIGNING_PASSWORD",
             "-keypass:env", "LYNER_SIGNING_PASSWORD"]
    KEYSTORE.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    if not exists:
        # Exclusive file placement avoids accidentally replacing an existing key.
        with tempfile.TemporaryDirectory(dir=KEYSTORE.parent) as temp:
            candidate = Path(temp) / "new.jks"
            subprocess.run(["keytool", "-genkeypair", "-keystore", str(candidate),
                            "-storetype", "JKS", "-alias", ALIAS, "-keyalg", "RSA",
                            "-keysize", "3072", "-validity", "10000",
                            "-dname", "CN=Lyner"] + flags, env=env, check=True)
            with KEYSTORE.open("xb") as dest:
                if os.name != "nt":
                    os.chmod(KEYSTORE, 0o600)
                dest.write(candidate.read_bytes())
    with tempfile.TemporaryDirectory() as temp:
        # A certificate request proves the private key can be unlocked.
        subprocess.run(["keytool", "-certreq", "-keystore", str(KEYSTORE),
                        "-alias", ALIAS, "-file", str(Path(temp) / "check.csr")]
                       + flags, env=env, check=True)
    print("Validated private key:", KEYSTORE)
    print("Back up this file and its password securely. Never commit or share them.")
    if args.upload:
        values = {
            "KEYSTORE_BASE64": base64.b64encode(KEYSTORE.read_bytes()),
            "KEYSTORE_PASSWORD": password.encode("utf-8"),
            "KEY_ALIAS": ALIAS.encode("ascii"),
            "KEY_PASSWORD": password.encode("utf-8"),
        }
        for name, value in values.items():
            subprocess.run(["gh", "secret", "set", name, "--repo", REPO],
                           input=value, check=True)
        print("All four GitHub Actions secrets configured.")
    else:
        print("To configure GitHub Actions, run again with --upload.")


if __name__ == "__main__":
    main()
