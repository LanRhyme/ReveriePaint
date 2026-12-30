#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Read-only desktop JNI and x64 binary checks. No native library is loaded.
#   scripts/check_desktop_native.sh                     # both Gradle targets
#   scripts/check_desktop_native.sh linux               # Linux build only
#   scripts/check_desktop_native.sh --classes desktop/build/classes/kotlin/main windows
#   OBJDUMP=/path/to/llvm-objdump scripts/check_desktop_native.sh file.so file.dll
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
# Keep objdump diagnostics in English and let javap resolve checkouts with non-ASCII paths.
export LC_ALL=C.UTF-8
exec python3 -B - "$root" "$@" <<'PY'
import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys

root = Path(sys.argv.pop(1))
parser = argparse.ArgumentParser(prog="scripts/check_desktop_native.sh",
    description="Check desktop JNI signatures, exports and runtime dependencies without loading binaries.")
parser.add_argument("--objdump", default=os.environ.get("OBJDUMP"), help="GNU objdump or llvm-objdump")
parser.add_argument("--classes", help="check compiled JNI descriptors using javap on this directory or jar")
parser.add_argument("targets", nargs="*", help="linux, windows, or .so/.dll paths (default: both Gradle outputs)")
args = parser.parse_args()
objdump = args.objdump or shutil.which("objdump") or shutil.which("llvm-objdump")
if not objdump:
    parser.error("Install GNU binutils or set OBJDUMP to llvm-objdump")

def check(condition, message):
    if not condition:
        sys.exit("ERROR " + message)

def run(*cmd):
    try:
        proc = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, errors="replace")
    except OSError as error:
        sys.exit(str(error))
    check(proc.returncode == 0, f"{cmd[0]} failed on {cmd[-1]}\n{proc.stderr.strip()}")
    return proc.stdout

def compare(label, expected, actual):
    missing = sorted(set(expected) - set(actual))
    extra = sorted(set(actual) - set(expected))
    check(not missing and not extra, f"{label} missing={missing} unexpected={extra}")

# The JNI symbol itself has no type information. Check the Kotlin native declarations
# against the JNI prototypes, including return types, receivers and argument order.
types = {
    "Unit": ("void", "V"), "Boolean": ("jboolean", "Z"), "Int": ("jint", "I"),
    "Long": ("jlong", "J"), "Float": ("jfloat", "F"), "String": ("jstring", "Ljava/lang/String;"),
    "String?": ("jstring", "Ljava/lang/String;"),
    "IntArray": ("jintArray", "[I"), "LongArray": ("jlongArray", "[J"),
    "FloatArray": ("jfloatArray", "[F"), "ByteArray": ("jbyteArray", "[B"),
    "Array<ByteArray>": ("jobjectArray", "[[B"), "Array<FloatArray?>?": ("jobjectArray", "[[F"),
    "Array<String>": ("jobjectArray", "[Ljava/lang/String;"), "Array<IntArray>": ("jobjectArray", "[[I"),
    "Array<IntArray?>?": ("jobjectArray", "[[I"), "IntArray?": ("jintArray", "[I"),
    "Array<Array<IntArray>>": ("jobjectArray", "[[[I"),
    "FloatArray?": ("jfloatArray", "[F"), "ByteArray?": ("jbyteArray", "[B"),
}
def source(path):
    text = path.read_text(encoding="utf-8")
    return re.sub(r"/\*.*?\*/|//[^\n]*", "", text, flags=re.S)

src = root / "desktop/src/main"
bridge = source(src / "kotlin/com/reverie/paint/desktop/core/ReverieCoreBridge.kt")
units = {p.name: source(p) for p in sorted((src / "cpp").glob("reverie_jni_*.cpp"))}
native = "\n".join(units.values())
package = re.search(r"^package\s+([\w.]+)", bridge, re.M)
check(package and "object ReverieCoreBridge" in bridge, "Missing desktop bridge declaration")
class_name = package.group(1) + ".ReverieCoreBridge"
types["ShapeRows"] = ("jobject", "L" + class_name.replace(".", "/") + "$ShapeRows;")
prefix = "Java_" + class_name.replace(".", "_") + "_"
cmake = (src / "cpp" / "CMakeLists.txt").read_text(encoding="utf-8")
for name, unit in units.items():
    check(f"JNICALL {prefix}##name" in unit and 'extern "C"' in unit, f"{name}: invalid JNI prefix or linkage")
    check(name in cmake.split(), f"{name} is missing from CMakeLists.txt")

expected, descriptors = {}, {}
declarations = re.findall(r"external\s+fun\s+(\w+)\s*\(([^)]*)\)(?:\s*:\s*([\w<>]+))?", bridge)
check(declarations and len(declarations) == len(re.findall(r"\bexternal\s+fun\b", bridge)),
      "Unrecognized Kotlin external method declaration")
for name, params, result in declarations:
    check(name not in expected and "_" not in name, f"{name} requires JNI name mangling")
    fields = [x.partition(":")[2].partition("=")[0].strip() for x in params.split(",") if x.strip()]
    result = result or "Unit"
    for type_name in fields + [result]:
        check(type_name in types, f"{name} has an unrecognized type {type_name}")
    expected[name] = [types[result][0], "JNIEnv*", "jobject"] + [types[t][0] for t in fields]
    descriptors[name] = "(" + "".join(types[t][1] for t in fields) + ")" + types[result][1]

prototypes = re.findall(r"JNIEXPORT\s+(\w+)\s+BRIDGE\((\w+)\)\s*\(([^)]*)\)\s*\{", native)
compare("C++ prototypes", expected, [name for _, name, _ in prototypes])
check(len(prototypes) == len(expected), "Duplicate desktop JNI prototype")
for result, name, params in prototypes:
    actual = [result]
    for param in params.split(","):
        match = re.fullmatch(r"\s*(JNIEnv\s*\*|j\w+)\s*(?:\w+)?\s*", param)
        check(match, f"Unrecognized JNI parameter in {name} ({param})")
        actual.append(match.group(1).replace(" ", ""))
    check(expected[name] == actual, f"{name} JNI expected={expected[name]} actual={actual}")
print(f"OK {len(expected)} Kotlin / C++ JNI signatures")

if args.classes:
    bytecode = run("javap", "-p", "-s", "-classpath", args.classes, class_name)
    compiled = re.findall(r"\bnative\s+\S+\s+(\w+)\([^)]*\);\s*descriptor:\s*(\S+)", bytecode)
    compare("JVM native declarations", descriptors, [name for name, _ in compiled])
    check(len(compiled) == len(descriptors), "Overloaded JVM native methods")
    for name, signature in compiled:
        check(descriptors[name] == signature, f"{name} JVM expected={descriptors[name]} actual={signature}")
    print(f"OK {len(compiled)} compiled JVM descriptors")

def windows(path, headers, details):
    check(re.search(r"file format (?:pei|coff)-x86-64\b", headers), f"{path} is not Windows x64")
    flags = re.search(r"^Characteristics\s+(0x[0-9a-fA-F]+)", details, re.M)
    check(flags and int(flags.group(1), 16) & 0x2000 and "PE32+" in details, f"{path} is not a PE32+ DLL")
    exports = re.split(r"\bExport Table(?:s)?\b", details, maxsplit=1)
    check(len(exports) == 2, f"No export table in {path}")
    imports = set(re.findall(r"DLL Name:\s*(\S+)", exports[0], re.I))
    check(imports, f"No Windows import table in {path}")
    system = re.compile(r"(?:kernel32|kernelbase|ntdll|msvcrt|ucrtbase|api-ms-win-(?:crt|core)-[a-z0-9-]+)\.dll", re.I)
    unexpected = sorted(lib for lib in imports if not system.fullmatch(lib))
    check(not unexpected, f"{path} requires unexpected runtime DLLs {unexpected}")
    return re.findall(r"\b(Java_\w+)\s*$", exports[1], re.M)

def linux(path, headers, details):
    check("file format elf64-x86-64" in headers, f"{path} is not Linux x64 ELF")
    check(re.search(r"\bSONAME\s+libreverie_desktop\.so\b", details), f"Invalid Linux SONAME for {path}")
    table = run(objdump, "-T", path)
    # Resolve strong imports statically against the host's x86-64 system libraries.
    # Unlike ldd -r, this never executes a user-supplied dynamic loader.
    ldconfig = shutil.which("ldconfig") or "/sbin/ldconfig"
    cache = {}
    for name, lib in re.findall(r"^\s*(\S+)\s+\([^)]*x86-64[^)]*\)\s+=>\s+(.+)$", run(ldconfig, "-p"), re.M):
        cache.setdefault(name, lib)
    # An optional Krita target stages its private libraries next to the native output directory.
    # Resolve these against that exact build, never a different system installation.
    runtime = path.parent.parent / "runtime"
    providers = set()
    needed = re.findall(r"\bNEEDED\s+(\S+)", details)
    check(needed, f"No Linux dynamic dependencies for {path}")
    for library in needed:
        if library.startswith("libkrita"):
            local = runtime / library
            check(local.is_file(), f"{path} cannot resolve bundled library {local}")
            cache[library] = local
        check(library in cache, f"{path} cannot resolve {library} on this host")
        for line in run(objdump, "-T", cache[library]).splitlines():
            parts = line.split()
            if "*UND*" in line or len(parts) < 5:
                continue
            providers.add(parts[-1])
            # GNU objdump prints ELF visibility after the symbol version for Qt exports.
            version = parts[-3] if parts[-2] == ".protected" else parts[-2]
            providers.add(parts[-1] + "@" + version.strip("()"))
    missing = []
    for line in table.splitlines():
        if "*UND*" not in line or "w" in line.split("*UND*")[0].split():
            continue
        parts = line.split()
        name = parts[-1]
        if parts[-2].startswith("("):
            name += "@" + parts[-2].strip("()")
        if name not in providers:
            missing.append(name)
    check(not missing, f"{path} has unresolved Linux symbols {sorted(missing)}")
    return re.findall(r"^.*\bDF\s+\.\S+\s+.*\b(Java_\w+)\s*$", table, re.M)

outputs = root / "desktop/build/native"
defaults = {"linux": outputs / "linux-x64/out/libreverie_desktop.so",
            "windows": outputs / "windows-x64/out/reverie_desktop.dll"}
for target in args.targets or defaults:
    path = defaults.get(target, Path(target)).resolve()
    check(path.is_file(), f"Missing {path}. Run :desktop:buildDesktopNative for this target first.")
    checker = {".so": linux, ".dll": windows}.get(path.suffix.lower())
    check(checker, f"Expected .so or .dll, got {path}")
    symbols = checker(path, run(objdump, "-f", path), run(objdump, "-p", path))
    compare(str(path), [prefix + name for name in expected], symbols)
    check(len(symbols) == len(expected), f"Duplicate JNI exports in {path}")
    print(f"OK {checker.__name__} x64, {len(symbols)} JNI exports and runtime dependencies ({path})")
PY
