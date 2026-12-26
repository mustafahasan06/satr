"""Create the portable Sater design kit after build_apk.py, mvn test and Boards.java."""
from pathlib import Path
import json
import xml.etree.ElementTree as ET
from zipfile import ZIP_DEFLATED, ZipFile

ROOT = Path(__file__).resolve().parents[1]
DIST = ROOT / "dist"
KIT = DIST / "Sater-Design.zip"
CATALOG = "iOS/Sater.xcassets"
INFO = {"author": "xcode", "version": 1}
# Only include labels that are platform independent. Review the rest with the iOS permission flow.
LABELS = """app_name language language_label welcome whose child self child_text self_text
pin_title pin_again pin_confirm_text pin_differs next save_pin erase wait_title wait_none wait_10
wait_60 wait_day done start later on off turn_on filters settings try_it try_title try_text
try_hint try_label preview preview_empty preview_private words strict strict_text lock lock_pin
help about words_text word_hint add delete covered_word empty_title empty_text back gate_child
wrong_pin blocked gate_waiting start_wait keep""".split()


def store(z, path, data):
    z.writestr(path, json.dumps(data, indent=2, ensure_ascii=False) + "\n")


def resource(folder, name):
    return ET.parse(ROOT / "res" / folder / f"{name}.xml").getroot()


def labels(z):
    tables = {}
    for lang, folder in [("en", "values"), ("ar", "values-ar")]:
        tables[lang] = {n.get("name"): n.text for n in resource(folder, "strings") if n.tag == "string"}
        z.write(ROOT / "res" / folder / "strings.xml", f"res/{folder}/strings.xml")
    if tables["en"].keys() != tables["ar"].keys():
        raise ValueError("English and Arabic string keys differ")
    entries = {}
    for key in LABELS:
        localized = {lang: {"stringUnit": {"state": "translated", "value": table[key]}}
                     for lang, table in tables.items()}
        entries[key] = {"extractionState": "manual", "localizations": localized}
    store(z, "iOS/Sater.xcstrings", {"sourceLanguage": "en", "strings": entries, "version": "1.0"})


def colour(hexcode, dark):
    # Android uses AARRGGBB when the colour is translucent.
    argb = hexcode.removeprefix("#").rjust(8, "F")
    components = {name: f"{int(argb[i:i+2], 16) / 255:.6f}"
                  for i, name in zip(range(0, 8, 2), ("alpha", "red", "green", "blue"))}
    result = {"idiom": "universal", "color": {"color-space": "srgb", "components": components}}
    if dark:
        result["appearances"] = [{"appearance": "luminosity", "value": "dark"}]
    return result


def palette(z):
    day = {n.get("name"): n.text for n in resource("values", "colors")}
    night = {n.get("name"): n.text for n in resource("values-night", "colors")}
    day.update(brand_navy="#26365E", brand_red="#CB4F60", brand_gold="#ECC17A")
    tokens = {}
    for key, value in day.items():
        variants = [colour(value, False)]
        if key in night:
            variants.append(colour(night[key], True))
        tokens[key] = {"light": value, "dark": night.get(key, value)}
        store(z, f"{CATALOG}/sater_{key}.colorset/Contents.json", {"info": INFO, "colors": variants})
    store(z, "design/colors.json", {"format": "#RRGGBB or #AARRGGBB", "colors": tokens})


def artwork(z):
    store(z, f"{CATALOG}/Contents.json", {"info": INFO})
    for folder in ["icons", "art"]:
        for svg in sorted((ROOT / "design" / folder).glob("*.svg")):
            z.write(svg, svg.relative_to(ROOT))
            if svg.stem == "app_icon":
                continue  # The app icon set uses the opaque PNG from Android's renderer.
            target = f"{CATALOG}/sater_{svg.stem}.imageset"
            template = folder == "icons" or svg.stem == "mono"
            svg_text = svg.read_text(encoding="utf-8").replace("currentColor", "#000000")
            z.writestr(f"{target}/{svg.name}", svg_text)
            store(z, f"{target}/Contents.json", {
                "info": INFO, "images": [{"idiom": "universal", "filename": svg.name}],
                "properties": {"preserves-vector-representation": True,
                               "template-rendering-intent": "template" if template else "original"}})
    target = f"{CATALOG}/SaterAppIcon.appiconset"
    icon = ROOT / "build/Sater-1024.png"
    data = icon.read_bytes()
    if data[16:24] != (1024).to_bytes(4, "big") * 2 or data[25] != 2:
        raise ValueError("Expected a 1024×1024 RGB PNG from Boards.java")
    z.write(icon, f"{target}/{icon.name}")
    store(z, f"{target}/Contents.json", {"info": INFO, "images": [
        {"idiom": "universal", "platform": "ios", "size": "1024x1024", "filename": icon.name}]})


def validate(path):
    with ZipFile(path) as z:
        names = z.namelist()
        if len(names) != len(set(names)) or z.testzip():
            raise ValueError("Invalid design archive")
        for name in names:
            if name.endswith((".json", ".xcstrings")):
                obj = json.loads(z.read(name))
                for item in obj.get("images", []):
                    z.getinfo(name.rsplit("/", 1)[0] + "/" + item["filename"])
            if name.endswith((".svg", ".xml")):
                ET.fromstring(z.read(name))


def main():
    DIST.mkdir(exist_ok=True)
    with ZipFile(DIST / "Sater.apk") as apk, ZipFile(KIT, "w", ZIP_DEFLATED) as z:
        artwork(z)
        palette(z)
        labels(z)
        for path in ("LICENSE", "licenses/credits.txt", "design/README.md", "docs/ios.md", "docs/screens-ar.png",
                     "docs/screens-en.png", "docs/bars.png"):
            z.write(ROOT / path, path)
        z.write(ROOT / "build/font-preview.png", "docs/font-preview.png")
        for language in ["ar", "en", "ar-night", "en-night"]:
            for state in ["1-welcome", "2-pin", "3-setup", "3a-restricted", "4-off", "5-home", "6-words",
                          "6a-empty", "6b-preview", "7-help", "7a-about", "8-gate", "9-wait", "9a-delay", "10-waiting"]:
                file = f"{language}-{state}.png"
                z.write(ROOT / "build/screens" / file, f"docs/screens/{file}")
        # Ship the exact same font and notices as the APK.
        for name in ("Sater.ttf", "credits.txt", "Childsafe-MIT.txt", "OFL.txt", "OFL-SatrText.txt"):
            z.writestr("font/" + name, apk.read("assets/" + name))
    validate(KIT)
    print(f"{KIT} · {KIT.stat().st_size:,} bytes · {len(LABELS)} bilingual labels")


if __name__ == "__main__":
    main()
