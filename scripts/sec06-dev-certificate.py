"""Create a short-lived localhost TLS certificate outside the repository, never overwrite.

Requires OpenSSL (Git for Windows' bundled OpenSSL is detected automatically).
No certificate is added to any trust store. Keep the resulting directory private.
"""
import argparse
import os
from pathlib import Path
import shutil
import subprocess


def main():
    default = Path(os.environ.get("LOCALAPPDATA", Path.home() / ".local/share")) / "DwaDispo/sec06-dev-tls"
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--directory", type=Path, default=default)
    parser.add_argument("--openssl", default=shutil.which("openssl"))
    args = parser.parse_args()
    openssl = args.openssl
    if not openssl and Path("C:/Program Files/Git/usr/bin/openssl.exe").is_file():
        openssl = "C:/Program Files/Git/usr/bin/openssl.exe"
    if not openssl:
        parser.error("OpenSSL is required; supply --openssl with its executable path")
    directory = args.directory.resolve()
    repository = Path(__file__).resolve().parents[1]
    if directory == repository or repository in directory.parents:
        parser.error("Certificates must be generated outside the repository")
    if any((directory / name).exists() for name in ("localhost.crt", "localhost.key")):
        parser.error("Refusing to overwrite certificates; choose another directory for renewal")
    directory.mkdir(mode=0o700, parents=True, exist_ok=True)
    if os.name == "nt":
        identity = subprocess.run(["whoami"], check=True, capture_output=True, text=True).stdout.strip()
        subprocess.run(["icacls", str(directory), "/inheritance:r", "/grant:r", identity + ":(OI)(CI)F"],
                       check=True, capture_output=True)
    else:
        directory.chmod(0o700)
    result = subprocess.run([openssl, "req", "-x509", "-newkey", "rsa:3072", "-sha256", "-nodes",
                            "-days", "14", "-subj", "/CN=dwadispo.localhost", "-addext",
                            "subjectAltName=DNS:dwadispo.localhost,DNS:localhost,IP:127.0.0.1,IP:::1",
                            "-keyout", str(directory / "localhost.key"),
                            "-out", str(directory / "localhost.crt")], capture_output=True, text=True)
    if result.returncode:
        raise RuntimeError("OpenSSL certificate generation failed: " + result.stderr)
    (directory / "localhost.key").chmod(0o600)
    print("SEC06_TLS_DIR=" + str(directory))
    print("Valid for 14 days; self-signed, not installed in the OS trust store.")


if __name__ == "__main__":
    main()
