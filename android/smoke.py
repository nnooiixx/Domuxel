#!/usr/bin/env python3
"""Opens the app on an emulator, taps through its screens and saves screenshots.

Fails when a button is missing or when the app crashes. Usage: smoke.py app.apk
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
            if n.get("text", "").strip().lower() == label.lower():
                x0, y0, x1, y1 = map(int, re.findall(r"\d+", n.get("bounds")))
                return (x0 + x1) // 2, (y0 + y1) // 2
        time.sleep(1)
    shot("missing")
    print("On screen:", [n.get("text") for n in nodes() if n.get("text")])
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


def main(apk):
    print(adb("install", "-r", "-g", apk))
    adb("logcat", "-c")
    print("\n".join(adb("shell", "dumpsys", "media.camera").splitlines()[:12]))
    adb("shell", "am", "start", "-W", "-n", f"{APP}/.HomesActivity")
    find("Nouvelle maison", 60)
    tap("Voir un exemple", 5)
    shot("viewer")
    tap("Rez-de-chaussée", 3)
    shot("ground")
    size = re.findall(r"\d+", adb("shell", "wm", "size"))
    w, h = int(size[0]), int(size[1])
    adb("shell", "input", "tap", str(w // 2), str(h // 2))
    time.sleep(2)
    shot("edit")
    find("Supprimer")
    back()
    tap("Plan 2D", 3)
    shot("plan")
    tap("Métré")
    shot("report")
    tap("Fermer")
    tap("Partager")
    tap("Plan coté (PDF)", 4)
    shot("share")
    back()
    if "Maison exemple.pdf" not in adb("shell", "ls", "/sdcard/Download"):
        sys.exit("the PDF was not written")
    back()
    find("Nouvelle maison")
    shot("homes")
    tap("Nouvelle maison")
    tap("OK", 12)
    shot("capture")
    if log := crash():
        sys.exit("The app crashed:\n" + log)
    lines = [x for x in adb("logcat", "-d").splitlines() if re.search(r"arcore|session_create|\bnative\b|com\.google\.ar", x, re.I)]
    print("\n".join(x[:230] for x in lines if re.search(r" [EWF] ", x))[-5000:])
    print("Smoke test passed")


main(sys.argv[1])
