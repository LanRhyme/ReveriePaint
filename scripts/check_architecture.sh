#!/usr/bin/env bash
set -euo pipefail

# ReveriePaint Architecture Guardrail Check Script
# Enforces architectural rules from AGENTS.md

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

ERRORS=0

echo "[1/4] Checking unidirectional dependencies (ui -> core -> model)..."

# Rule: model must not depend on core or ui
if grep -rnE "import com\.reverie\.paint\.(core|ui)" app/src/main/java/com/reverie/paint/model/ 2>/dev/null; then
    echo "ERROR: Architecture violation: 'model' layer cannot import 'core' or 'ui'"
    ERRORS=$((ERRORS + 1))
fi

# Rule: model must not depend on Android runtime APIs (androidx.annotation is compile-time only and allowed)
MODEL_ANDROID=$(grep -rnE '^[[:space:]]*import[[:space:]]+(android|androidx)\.' app/src/main/java/com/reverie/paint/model/ --include='*.kt' 2>/dev/null \
    | grep -vE 'import androidx\.annotation\.' || true)
if [ -n "$MODEL_ANDROID" ]; then
    echo "ERROR: Architecture violation: 'model' layer must stay pure Kotlin (no android.*/androidx.* runtime imports):"
    echo "$MODEL_ANDROID"
    ERRORS=$((ERRORS + 1))
fi

# Rule: core must not depend on ui layer / MainActivity.
# Detect fully-qualified references too, not just `import` lines: the old import-only grep
# let 40+ reverse references (com.reverie.paint.ui.* inline / com.reverie.paint.MainActivity)
# slip through while the gate stayed green. Comment lines are excluded.
CORE_TO_UI=$(grep -rnE "(com\.reverie\.paint\.ui\.|com\.reverie\.paint\.MainActivity\b)" \
    app/src/main/java/com/reverie/paint/core/ --include='*.kt' 2>/dev/null \
    | grep -vE '^[^:]+:[0-9]+:[[:space:]]*(//|\*|/\*)' || true)
if [ -n "$CORE_TO_UI" ]; then
    echo "ERROR: Architecture violation: 'core' layer cannot reference 'ui' or MainActivity:"
    echo "$CORE_TO_UI"
    ERRORS=$((ERRORS + 1))
fi

echo "[2/4] Checking JNI boundary encapsulation..."

# Rule: JNI native methods can only be declared in ReverieCoreBridge.kt
ILLEGAL_NATIVE=$(grep -rn "external fun " app/src/main/java/ 2>/dev/null | grep -v "ReverieCoreBridge.kt" || true)
if [ -n "$ILLEGAL_NATIVE" ]; then
    echo "ERROR: JNI boundary violation: 'external fun' found outside ReverieCoreBridge.kt:"
    echo "$ILLEGAL_NATIVE"
    ERRORS=$((ERRORS + 1))
fi

echo "[3/4] Checking C++ SPDX license headers..."

# Rule: C++ files must contain SPDX GPL header
for f in $(find app/src/main/cpp -type f \( -name "*.cpp" -o -name "*.h" \)); do
    if ! grep -qE "SPDX-License-Identifier: GPL-(2\.0|3\.0)-or-later" "$f"; then
        echo "ERROR: Missing SPDX GPL header in C++ file: $f"
        ERRORS=$((ERRORS + 1))
    fi
done

echo "[4/4] Checking banned process-aborting system APIs..."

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

if [ "$ERRORS" -gt 0 ]; then
    echo "Architecture check failed with $ERRORS error(s)"
    exit 1
fi

echo "All architecture guardrail checks passed successfully"
exit 0
