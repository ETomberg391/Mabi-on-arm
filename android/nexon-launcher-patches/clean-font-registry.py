#!/usr/bin/env python3
"""Drop Wine font-registry entries whose font file is not in drive_c/windows/Fonts.

Wine on the Android rootfs boots with 227 host/Unix font entries under
\\??\\unix\\system\\fonts and several Z:\\opt\\wine entries. The rootfs has no
/system/fonts, so the launcher's DirectWrite font matching never sees the
Microsoft faces and the login page stays blank. Keep only entries whose file
exists in C:\\windows\\Fonts, normalizing paths to relative basenames.

Run with the prefix stopped (no wineserver live):
    python3 clean-font-registry.py /path/to/prefix
"""
import os
import sys

FONT_SECTIONS = {
    r"Software\\Microsoft\\Windows\\CurrentVersion\\Fonts",
    r"Software\\Microsoft\\Windows NT\\CurrentVersion\\Fonts",
    r"Software\\Wow6432Node\\Microsoft\\Windows NT\\CurrentVersion\\Fonts",
    r"Software\\Wine\\Fonts\\External Fonts",
}


def clean(path, allowed):
    with open(path, "rb") as f:
        text = f.read().decode("utf-8", "surrogateescape")
    out = []
    section = None
    kept = dropped = 0
    for line in text.splitlines(True):
        stripped = line.strip()
        if stripped.startswith("["):
            section = stripped[1:stripped.rfind("]")] if "]" in stripped else None
            out.append(line)
            continue
        if section in FONT_SECTIONS and "=" in line:
            name, val = line.split("=", 1)
            v = val.strip()
            if len(v) >= 2 and v[0] == '"' and v[-1] == '"':
                base = v[1:-1].replace("\\\\", "\\").replace("/", "\\").split("\\")[-1]
                if base.lower() in allowed:
                    out.append(name + '="' + base + '"\n')
                    kept += 1
                else:
                    dropped += 1
                continue
        out.append(line)
    with open(path, "wb") as f:
        f.write("".join(out).encode("utf-8", "surrogateescape"))
    print(f"{path}: kept {kept}, dropped {dropped}")


def main():
    prefix = sys.argv[1] if len(sys.argv) > 1 else os.path.expanduser("~/.wine")
    fonts_dir = os.path.join(prefix, "drive_c", "windows", "Fonts")
    allowed = {n.lower() for n in os.listdir(fonts_dir)} if os.path.isdir(fonts_dir) else set()
    for name in ("system.reg", "user.reg"):
        p = os.path.join(prefix, name)
        if os.path.isfile(p):
            clean(p, allowed)


if __name__ == "__main__":
    main()
