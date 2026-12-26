#!/usr/bin/env bash
set -euo pipefail

# ReveriePaint Architecture Guardrail Check Script
# Enforces architectural rules from AGENTS.md

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

ERRORS=0

echo "[1/5] Checking unidirectional dependencies (ui -> core -> model)..."

# Match imports and inline qualified names in both layers, excluding comment-only lines.
check_layer_references() {
    local layer="$1" forbidden="$2" matches
    matches=$(grep -rnE --include='*.kt' "com\.reverie\.paint\.($forbidden)\\b" \
        "app/src/main/java/com/reverie/paint/$layer/" \
        | grep -vE '^[^:]+:[0-9]+:[[:space:]]*(//|\*|/\*)' || true)
    if [ -n "$matches" ]; then
        echo "ERROR: Architecture violation: '$layer' cannot reference $forbidden:"
        echo "$matches"
        ERRORS=$((ERRORS + 1))
    fi
}

check_layer_references model 'core|ui|MainActivity'
check_layer_references core 'ui|MainActivity'

# Neither the common data models nor their Android/JVM codecs may import a host.
SHARED_MODELS=({workspace-core,document-core}/src/{commonMain,jvmSharedMain}/kotlin)
SHARED_UI=studio-ui/src/commonMain/kotlin
DESKTOP=desktop/src/main/kotlin
check_shared_imports() {
    local forbidden="$1" matches
    shift
    matches=$(grep -rnE --include='*.kt' "^[[:space:]]*import[[:space:]]+($forbidden)\." "$@" || true)
    if [ -n "$matches" ]; then
        echo "ERROR: Platform or UI dependencies in shared code:"
        echo "$matches"
        ERRORS=$((ERRORS + 1))
    fi
}
HOST='com\.reverie\.paint\.(desktop|core|ui|MainActivity|R)'
check_shared_imports "android|androidx|java\.awt|javax\.swing|$HOST|com\.reverie\.paint\.studio" "${SHARED_MODELS[@]}"
check_shared_imports "android|java|javax|$HOST" "$SHARED_UI"
check_shared_imports 'android|com\.reverie\.paint\.(core|ui|MainActivity|R)' "$DESKTOP"

# Rule: model must not depend on Android runtime APIs (androidx.annotation is compile-time only and allowed)
MODEL_ANDROID=$(grep -rnE '^[[:space:]]*import[[:space:]]+(android|androidx)\.' app/src/main/java/com/reverie/paint/model/ --include='*.kt' 2>/dev/null \
    | grep -vE 'import androidx\.annotation\.' || true)
if [ -n "$MODEL_ANDROID" ]; then
    echo "ERROR: Architecture violation: 'model' layer must stay pure Kotlin (no android.*/androidx.* runtime imports):"
    echo "$MODEL_ANDROID"
    ERRORS=$((ERRORS + 1))
fi

echo "[2/5] Checking JNI boundary encapsulation..."

# Rule: JNI native methods can only be declared in ReverieCoreBridge.kt
ILLEGAL_NATIVE=$(grep -rnE --include='*.kt' 'external[[:space:]]+fun[[:space:]]' \
    app/src/main/java/ "${SHARED_MODELS[@]}" "$SHARED_UI" "$DESKTOP" \
    | grep -vE '/(desktop/)?core/ReverieCoreBridge\.kt:' || true)
if [ -n "$ILLEGAL_NATIVE" ]; then
    echo "ERROR: JNI boundary violation: 'external fun' found outside ReverieCoreBridge.kt:"
    echo "$ILLEGAL_NATIVE"
    ERRORS=$((ERRORS + 1))
fi

echo "[3/5] Checking C++ SPDX license headers..."

# Rule: C++ files must contain SPDX GPL header
for f in $(find app/src/main/cpp desktop/src/main/{cpp,launcher} -type f \( -name "*.cpp" -o -name "*.h" \)); do
    if ! grep -qE "SPDX-License-Identifier: GPL-(2\.0|3\.0)-or-later" "$f"; then
        echo "ERROR: Missing SPDX GPL header in C++ file: $f"
        ERRORS=$((ERRORS + 1))
    fi
done

echo "[4/5] Checking banned process-aborting system APIs..."

# Rule: never (re)introduce Android's system motion predictor. Its native libinput
# MotionPredictor::initializeObjects() calls LOG_ALWAYS_FATAL_IF(!mModel) -> abort() the
# whole process when the device ROM lacks/corrupts the prediction model, so Kotlin-side
# try/catch cannot intercept it. This crashed v1.4.0 (commit dcb5af0a) and v1.11.4 on
# vivo PA2473. See docs/incidents/INCIDENT-1.11.4-MOTIONPREDICTOR-ABORT.md
BANNED_PREDICTOR=$(grep -rnE "androidx\.input\.motionprediction|android\.view\.MotionPredictor|MotionEventPredictor" app/src/main/java/ 2>/dev/null \
    | grep -vE "^[^:]+:[0-9]+:[[:space:]]*(//|\*|/\*)" || true)
if [ -n "$BANNED_PREDICTOR" ]; then
    echo "ERROR: Banned API: Android system MotionPredictor aborts the process on model-less ROMs:"
    echo "$BANNED_PREDICTOR"
    echo "       Use the OEM reflection predictors or UniversalKalmanPredictor instead."
    ERRORS=$((ERRORS + 1))
fi

# Rule: the corresponding Jetpack dependency must not come back either
if grep -qE 'implementation\("androidx\.input:input-motionprediction' app/build.gradle.kts 2>/dev/null; then
    echo "ERROR: Banned dependency androidx.input:input-motionprediction in app/build.gradle.kts"
    ERRORS=$((ERRORS + 1))
fi

echo "[5/5] Checking ViewModel state ownership..."

# Kotlin allocates the delegate of a top-level extension once for the entire process.
# Top-level vars in partial files also outlive their owner. Match plain properties
# separately so forwarding extension getters/setters remain allowed.
SHARED_STATE=$(grep -nE \
    -e '^(@[[:alnum:]_]+ )*(internal |private |public )?var [[:alnum:]_]+([[:space:]]|:|=|$)' \
    -e '^(internal |private |public )?(val|var) PaintViewModel\.[[:alnum:]_]+.* by (androidx\.compose\.runtime\.)?mutable(Int|Long|Float|Double)?StateOf\(' \
    app/src/main/java/com/reverie/paint/core/PaintViewModel*.kt || true)
if [ -n "$SHARED_STATE" ]; then
    echo "ERROR: Move shared mutable properties into their owning session or cache:"
    echo "$SHARED_STATE"
    ERRORS=$((ERRORS + 1))
fi

if [ "$ERRORS" -gt 0 ]; then
    echo "Architecture check failed with $ERRORS error(s)"
    exit 1
fi

echo "All architecture guardrail checks passed successfully"
exit 0
