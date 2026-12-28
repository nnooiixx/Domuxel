#!/usr/bin/env python3
"""Opens the app on an emulator, taps through its screens and saves screenshots.

Fails when a button is missing or when the app crashes. Usage: smoke.py rehearsal.apk debug.apk
"""
import base64
import io
import pathlib
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

from PIL import Image

APP = "app.domuxel"
SHOTS = pathlib.Path("shots")


def adb(*args, binary=False):
    out = subprocess.run(["adb", *args], capture_output=True, timeout=120).stdout
    return out if binary else out.decode(errors="replace")


def nodes():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    text = adb("shell", "cat", "/sdcard/ui.xml")
    try:
        return list(ET.fromstring(text[text.index("<?xml"):]).iter("node"))
    except (ValueError, ET.ParseError):
        return []


def find(label, wait=30):
    end = time.time() + wait
    while time.time() < end:
        for n in nodes():
            if label.lower() in (n.get("text", "").strip().lower(), n.get("content-desc", "").strip().lower()):
                x0, y0, x1, y1 = map(int, re.findall(r"\d+", n.get("bounds")))
                return (x0 + x1) // 2, (y0 + y1) // 2
        time.sleep(1)
    shot("missing")
    print("On screen:", [n.get("text") or n.get("content-desc") for n in nodes() if n.get("text") or n.get("content-desc")])
    sys.exit(f"'{label}' not found\n{crash()}")


def tap(label, pause=2.0):
    x, y = find(label)
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(pause)


def shot(name):
    SHOTS.mkdir(exist_ok=True)
    im = Image.open(io.BytesIO(adb("exec-out", "screencap", "-p", binary=True))).convert("RGB")
    im.thumbnail((720, 1280))
    im.save(SHOTS / f"{name}.jpg", quality=72)
    # Also in the log, for tools that cannot download artifacts.
    data = base64.b64encode((SHOTS / f"{name}.jpg").read_bytes()).decode()
    for i in range(0, len(data), 4000):
        print(f"SHOT {name} {data[i:i + 4000]}")


def crash():
    log = adb("logcat", "-d", "-b", "crash")
    return log[-6000:] if APP in log else ""


def back():
    adb("shell", "input", "keyevent", "BACK")
    time.sleep(1.5)


def main(apk, debug):
    print(adb("install", "-r", "-g", apk))
    adb("logcat", "-c")
    adb("shell", "am", "start", "-W", "-n", f"{APP}/.HomesActivity")
    find("Nouvelle maison", 60)
    shot("welcome")
    tap("Voir un exemple", 9)
    shot("viewer")
    time.sleep(8)
    print(adb("logcat", "-d", "-s", "Domuxel"))
    shot("viewer")
    tap("Rez-de-chaussée", 5)
    shot("ground")
    size = re.findall(r"\d+", adb("shell", "wm", "size"))
    w, h = int(size[0]), int(size[1])
    x, y = find("Coupe")
    adb("shell", "input", "tap", str(int(w * 0.62)), str(y))
    time.sleep(5)
    shot("cut")
    adb("shell", "input", "tap", str(int(w * 0.42)), str(int(h * 0.45)))
    time.sleep(4)
    find("Supprimer")
    shot("inspector")
    back()
    tap("Plan", 3)
    shot("plan")
    tap("Métré", 3)
    shot("quantities")
    tap("Partager")
    shot("share")
    tap("Plan coté", 5)
    if "Maison exemple.pdf" not in adb("shell", "ls", "/sdcard/Download"):
        sys.exit("the PDF was not written")
    back()
    back()
    find("Nouvelle maison")
    adb("shell", "cmd", "uimode", "night", "yes")
    time.sleep(4)
    shot("dark")
    tap("Maison exemple", 9)
    shot("viewer_dark")
    back()
    tap("Nouvelle maison")
    shot("name")
    tap("Commencer", 10)
    shot("capture")
    if log := crash():
        sys.exit("The app crashed:\n" + log)

    # The debug build adds a page that runs the object detector on a photo of cats and dogs.
    adb("uninstall", APP)
    print(adb("install", "-r", "-g", debug))
    adb("shell", "am", "start", "-W", "-n", f"{APP}/.ProbeActivity")
    time.sleep(8)
    text = " ".join(n.get("text", "") for n in nodes())
    print("Detector:", text)
    if "labels=[16" not in text:
        sys.exit("the detector did not recognise the cats\n" + crash())
    print("Smoke test passed")


main(*sys.argv[1:3])
