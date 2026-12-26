# SPDX-License-Identifier: GPL-3.0-or-later
"""Smoke test the optional Linux menu entry in a temporary XDG profile."""
from pathlib import Path
import os
import shutil
import subprocess
import tempfile
import time

root = Path(__file__).resolve().parent.parent
install = root / "desktop/src/main/launcher/install-menu"


def check(folder, name):
    app = folder / name
    app.mkdir()
    command = app / "install-menu"
    shutil.copy(install, command)
    (app / "icon.png").touch()
    probe = app / "ReveriePaint"
    probe.write_text('#!/bin/sh\nprintf "%s" "$1" > "$HOME/opened"\n')
    probe.chmod(0o755)
    env = {
        "HOME": str(folder), "PATH": os.defpath, "LANG": "C.UTF-8", "XDG_DATA_HOME": str(folder / "data home"),
        "GIO_USE_VFS": "local", "DBUS_SESSION_BUS_ADDRESS": "disabled:",
    }
    entry = Path(env["XDG_DATA_HOME"]) / "applications/com.reverie.paint.Portable.desktop"
    result = subprocess.check_output([command], env=env, text=True)
    assert Path(result.strip()) == entry
    contents = entry.read_text()
    assert "Type=Application" in contents and "MimeType=" not in contents and " %f\n" in contents
    if shutil.which("desktop-file-validate"):
        subprocess.run(["desktop-file-validate", entry], env=env, check=True)
    if shutil.which("gio"):
        doc = folder / "作品 #🌙.ora"
        doc.touch()
        subprocess.run(["gio", "launch", entry, doc], env=env, check=True)
        opened = folder / "opened"
        for _ in range(100):
            if opened.exists() and opened.read_text() == str(doc):
                break
            time.sleep(.02)
        else:
            raise AssertionError("Launcher did not receive the expected document")
    assert subprocess.check_output([command], env=env, text=True) == result
    subprocess.run([command, "--remove"], env=env, check=True)
    assert not entry.exists()
    entry.write_text("unrelated")
    for args in ([], ["--remove"]):
        refusal = subprocess.run([command, *args], env=env, stderr=subprocess.PIPE)
        assert refusal.returncode and entry.read_text() == "unrelated"


if __name__ == "__main__":
    for name in ["ReveriePaint", "中文 安装目录", '100% $test \u0060name\u0060 "quote" & \\']:
        with tempfile.TemporaryDirectory() as temp:
            check(Path(temp), name)
    print("Linux desktop entry checked")
