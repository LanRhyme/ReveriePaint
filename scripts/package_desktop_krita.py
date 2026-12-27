#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Stage the Krita SONAME closure of the Linux JNI library. Never modify the input build."""
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory


def dynamic(path):
    return subprocess.check_output(["readelf", "-d", path], env=dict(os.environ, LC_ALL="C"), text=True)


# Load only these paint engines and the filters referenced by the packaged presets.
PLUGINS = (
    "defaultpaintops", "colorsmudgepaintop", "roundmarkerpaintop", "spraypaintop", "sketchpaintop",
    "hairypaintop", "curvepaintop", "experimentpaintop", "gridpaintop", "particlepaintop",
    "hatchingpaintop", "deformpaintop", "tangentnormalpaintop", "filterop", "blurfilter",
    "unsharpfilter", "_colorspaces_extensions", "mypaintop",
)


def stage(jni, binary_dir, destination, assets):
    names = set()
    plugins = [binary_dir / f"krita{name}.so" for name in PLUGINS]
    pending = [jni, *plugins]
    while pending:
        current = pending.pop()
        for name in re.findall(r"\(NEEDED\).*?\[(libkrita[^\]]+)\]", dynamic(current)):
            if name in names:
                continue
            if not re.fullmatch(r"libkrita\w+\.so(?:\.\d+)*", name):
                raise ValueError(f"Invalid Krita SONAME {name}")
            library = binary_dir / name
            if not library.is_file() or f"Library soname: [{name}]" not in dynamic(library):
                raise ValueError(f"Missing or mismatched Krita library {library}")
            pending.append(library)
            names.add(name)
    if not any(name.startswith("libkritaimage.so") for name in names):
        raise ValueError("Krita build did not link libkritaimage")
    destination.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=destination.parent) as tmp:
        for name in sorted(names):
            out = Path(tmp) / name
            shutil.copyfile(binary_dir / name, out)
            subprocess.run(["strip", "--strip-unneeded", out], check=True)
            subprocess.run(["patchelf", "--set-rpath", "$ORIGIN", out], check=True)
        for previous in destination.glob("libkrita*.so*"):
            if previous.name not in names:
                previous.unlink()
        for name in names:
            (Path(tmp) / name).replace(destination / name)
    modules = destination / "paintops"
    modules.mkdir(exist_ok=True)
    entries = []
    for plugin in plugins:
        out = modules / plugin.name
        shutil.copyfile(plugin, out)
        subprocess.run(["strip", "--strip-unneeded", out], check=True)
        subprocess.run(["patchelf", "--set-rpath", "$ORIGIN/..", out], check=True)
        entries.append(f"paintops/{plugin.name}")
    for folder in ("brushes", "patterns", "paintoppresets"):
        for asset in sorted((assets / folder).iterdir()):
            if not asset.is_file() or (folder == "paintoppresets" and asset.suffix not in (".kpp", ".myb")):
                continue
            # The desktop input lacks a clone source, the legacy Dyna engine and pen tilt.
            if asset.name in {"Clone_tool.kpp", "v)_Clone_Tool.kpp", "Special_dyna_dots.kpp", "Block_tilt.kpp"}:
                continue
            entries.append(f"{folder}/{asset.name}")
    (destination / "krita-resources.txt").write_text("".join(n + "\n" for n in entries), encoding="utf-8")
    (destination / "krita-libraries.txt").write_text("".join(n + "\n" for n in sorted(names)))
    print(f"Staged {len(names)} Krita libraries")


if __name__ == "__main__":
    stage(*(Path(arg) for arg in sys.argv[1:]))
