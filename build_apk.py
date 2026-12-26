"""Build dist/Sater.apk without the Android SDK, from open-source tools on Maven.

Needs Python 3.11 and a JDK, both or newer: JDK 17 to build, 21 to test. Run: python build_apk.py    Test: mvn test
"""
import argparse
import hashlib
import io
import secrets
import shutil
import subprocess
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).parent
DIST = ROOT / "dist"
TOOLS = ROOT / "tools"
KEYS = Path.home() / ".satr"  # outside the project, so the signing key cannot be uploaded by mistake
FONT = "https://github.com/mustafahasan06/satr-font/releases/download/v0.3.0"
GOOGLE = "https://dl.google.com/dl/android/maven2/com/android/tools"
# Windows only. For Linux or macOS use aapt2's -linux or -osx jar and its hash.
PARTS = {
    # The font holds all the word rules. For a newer one, change the version in FONT and the three hashes.
    "font": (f"{FONT}/Sater.ttf", "f3cf6a6432a979a64b10275dec294fc9ac6cae46eb6113ab7625ca2ab7b099d4"),
    "phrases": (f"{FONT}/phrases.txt", "58a3024d76868bc3ab5ea02579d1c18f02301e77b2633e00f0c305dce6370a71"),
    "words": (f"{FONT}/test.py", "664dbad07c8a79af2dc0be9a6cebfc5b414a5d1f81cb3ca822cd8ab6f952b7e5"),  # its word lists, for SatrTest.java
    "aapt2": (f"{GOOGLE}/build/aapt2/8.13.2-14304508/aapt2-8.13.2-14304508-windows.jar",
              "5dc730c3dc454b76d779a46036c06fd9c874039a31e22214434ecdbe64c3300a"),
    "r8": (f"{GOOGLE}/r8/8.13.19/r8-8.13.19.jar", "7712edbae6a71f35937ffc1bd5f4c202919ef2a5e58d3c3544015a868a3cf457"),
    "apksig": (f"{GOOGLE}/build/apksig/8.13.2/apksig-8.13.2.jar",
               "c070ed1394629d74641aa0906f60b2ffa1ee77e6366a1f93437f59717b1aeb89"),
    # Android 16 itself, built from its public source code by the Robolectric project (197 MB).
    "android": ("https://repo1.maven.org/maven2/org/robolectric/android-all/16-robolectric-13921718/"
                "android-all-16-robolectric-13921718.jar", "8b74a0a137330658d2f33f0dc715d42734f74ba8b2d7014fc2e95aa40d3f682d"),
}


def tool(name):
    url, want = PARTS[name]
    path = TOOLS / url.rsplit("/", 1)[1]
    if not path.exists() or sha256(path) != want:
        print("downloading", path.name)
        TOOLS.mkdir(exist_ok=True)
        part = path.with_suffix(".part")
        with urllib.request.urlopen(url) as r, open(part, "wb") as f:
            shutil.copyfileobj(r, f)
        if sha256(part) != want:
            raise SystemExit(f"{url} is not the expected file")
        part.replace(path)
    return path


def sha256(path):
    with open(path, "rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def run(*cmd):
    subprocess.run([str(c) for c in cmd], check=True)


def java_home():
    """The JDK in use. It has the java.* classes, which the Android jar leaves out."""
    info = subprocess.run(["java", "-XshowSettings:properties", "-version"], capture_output=True, text=True).stderr
    return next(l.split("=", 1)[1].strip() for l in info.splitlines() if l.strip().startswith("java.home ="))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--font", type=Path, help="Local Sater.ttf from a matching satr-font build")
    args = parser.parse_args()
    font = args.font or tool("font")
    if not font.is_file():
        parser.error(f"Font file not found: {font}")
    android, r8, apksig = tool("android"), tool("r8"), tool("apksig")
    with zipfile.ZipFile(tool("aapt2")) as z:
        aapt2 = z.extract("aapt2.exe", TOOLS)
    tool("words")
    # Android only installs an update signed with the same key. Back this folder up and never share it.
    key, password = KEYS / "key.p12", KEYS / "password.txt"
    if not key.exists():
        KEYS.mkdir(exist_ok=True)
        password.write_text(secrets.token_urlsafe(24), encoding="ascii")
        run("keytool", "-genkeypair", "-keystore", key, "-storetype", "PKCS12", "-storepass:file", password, "-alias", "satr",
            "-keyalg", "RSA", "-keysize", "4096", "-validity", "20000", "-dname", "CN=Sater")
        print("made a new signing key in", KEYS)

    out = ROOT / "build"
    # javac inlines R IDs. Recompile tests after relinking resources, including when the tests did not change.
    shutil.rmtree(out / "maven/test-classes", ignore_errors=True)
    for d in ("gen", "classes", "dex", "assets"):
        shutil.rmtree(out / d, ignore_errors=True)
        (out / d).mkdir(parents=True)
    shutil.copy(font, out / "assets" / "Sater.ttf")
    for f in (tool("phrases"), *(ROOT / "licenses").iterdir()):  # licences have to travel with the font
        shutil.copy(f, out / "assets")
    DIST.mkdir(exist_ok=True)
    run(aapt2, "compile", "--dir", ROOT / "res", "-o", out / "res.zip")
    run(aapt2, "link", "-I", android, "--manifest", ROOT / "AndroidManifest.xml", "-A", out / "assets",
        "--java", out / "gen", "-o", out / "app.apk", out / "res.zip")
    run("javac", "-nowarn", "-Xlint:-options", "-encoding", "UTF-8", "-source", "17", "-target", "17", "-cp", android,
        "-d", out / "classes", *(ROOT / "src").rglob("*.java"), *(out / "gen").rglob("*.java"))
    run("java", "-cp", r8, "com.android.tools.r8.D8", "--release", "--min-api", "33", "--lib", android, "--lib", java_home(),
        "--output", out / "dex", *(out / "classes").rglob("*.class"))
    with zipfile.ZipFile(out / "app.apk", "a", zipfile.ZIP_DEFLATED) as z:
        z.write(out / "dex/classes.dex", "classes.dex")
    run("java", "-cp", apksig, ROOT / "Sign.java", out / "app.apk", DIST / "Sater.apk", key, password)

    apk = (DIST / "Sater.apk").read_bytes()
    with zipfile.ZipFile(io.BytesIO(apk)) as z:  # Android 11+ refuses an APK that breaks this rule
        table = z.getinfo("resources.arsc")
        at = table.header_offset
        start = at + 30 + int.from_bytes(apk[at + 26:at + 28], "little") + int.from_bytes(apk[at + 28:at + 30], "little")
        assert table.compress_type == zipfile.ZIP_STORED and start % 4 == 0, "resources.arsc must be uncompressed and aligned"
    print(f"saved {DIST / 'Sater.apk'} ({len(apk) // 1024} KB)")


if __name__ == "__main__":
    main()
