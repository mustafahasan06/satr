"""Compile the project's path-only SVG subset into checked-in VectorDrawables. No dependencies."""
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parent
OUT = ROOT.parent / "res/drawable"
ANDROID = "http://schemas.android.com/apk/res/android"
AAPT = "http://schemas.android.com/aapt"
ET.register_namespace("android", ANDROID)
ET.register_namespace("aapt", AAPT)


def attrs(**attributes):
    return {f"{{{ANDROID}}}{k}": str(v) for k, v in attributes.items() if v is not None}


def add(parent, node, gradients):
    if node.tag.endswith("defs"):
        return
    tag = node.tag.split("}")[-1]
    if tag == "title":
        return
    if tag == "g":
        operation, values = node.attrib["transform"][:-1].split("(")
        names = {"translate": ["translateX", "translateY"], "rotate": ["rotation", "pivotX", "pivotY"],
                 "scale": ["scaleX", "scaleY"]}[operation]
        args = values.split()
        if operation == "scale" and len(args) == 1:
            args *= 2
        container = ET.SubElement(parent, "group", attrs(**dict(zip(names, args, strict=True))))
        for child in node:
            add(container, child, gradients)
        return
    assert tag == "path"
    def color(key):
        value = node.get(key)
        if value and value.startswith("url("):
            return None
        return {"none": None, "currentColor": "@color/ink"}.get(value, value)
    path = ET.SubElement(parent, "path", attrs(pathData=node.attrib["d"], fillColor=color("fill"),
        fillAlpha=node.get("fill-opacity"), fillType="evenOdd" if node.get("fill-rule") == "evenodd" else None,
        strokeColor=color("stroke"), strokeWidth=node.get("stroke-width"), strokeLineCap=node.get("stroke-linecap"),
        strokeLineJoin=node.get("stroke-linejoin")))
    fill = node.get("fill", "")
    if fill.startswith("url(#"):
        spec = gradients[fill[5:-1]]
        attr = ET.SubElement(path, f"{{{AAPT}}}attr", name="android:fillColor")
        grad = ET.SubElement(attr, "gradient", attrs(type="linear", startX=spec.get("x1"), startY=spec.get("y1"),
                                                  endX=spec.get("x2"), endY=spec.get("y2")))
        for stop in spec:
            alpha = round(float(stop.get("stop-opacity", 1)) * 255)
            color = f"#{alpha:02X}" + stop.attrib["stop-color"][1:]
            ET.SubElement(grad, "item", attrs(color=color, offset=stop.get("offset")))


def convert(file, name, launcher=False):
    source = ET.parse(file).getroot()
    width, height = source.attrib["viewBox"].split()[2:]
    if launcher:
        width = height = "108"
    vector = ET.Element("vector", attrs(width=width+"dp", height=height+"dp", viewportWidth=width, viewportHeight=height,
        autoMirrored="true" if name in {"go", "back"} else None))
    group = ET.SubElement(vector, "group", attrs(translateX=24, translateY=24, scaleX=1.5, scaleY=1.5)) if launcher else vector
    gradients = {g.attrib["id"]: g for g in source.findall(".//{*}linearGradient")}
    for child in source:
        add(group, child, gradients)
    ET.indent(vector)
    (OUT / (name+".xml")).write_text(ET.tostring(vector, encoding="unicode")+"\n", encoding="utf-8")


if __name__ == "__main__":
    for file in (ROOT / "icons").glob("*.svg"):
        convert(file, file.stem)
    for name in ("brand", "launcher", "welcome", "active", "paused", "valance"):
        convert(ROOT / f"art/{name}.svg", "art_"+name)
    convert(ROOT / "art/launcher.svg", "icon_front", True)
    convert(ROOT / "art/mono.svg", "icon_mono", True)
    convert(ROOT / "art/mono.svg", "mark")
