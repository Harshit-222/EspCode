#!/usr/bin/env bash
# Patches espressif/crosstool-NG so GMP builds for an Android host (32-bit ARM text relocations /
# hand-written assembly break the link otherwise). Run from the crosstool-NG checkout root.
# Fails loudly if the upstream script changed and a patch no longer applies.
set -Eeuo pipefail

GMP_SCRIPT="scripts/build/companion_libs/100-gmp.sh"
[ -f "$GMP_SCRIPT" ] || { echo "error: $GMP_SCRIPT not found (run from the crosstool-NG root)" >&2; exit 1; }

sed -i 's/\*darwin\*/*darwin*|*android*/g' "$GMP_SCRIPT"
sed -i 's/--with-pic/--with-pic" "--disable-assembly/g' "$GMP_SCRIPT"

grep -q '\*darwin\*|\*android\*' "$GMP_SCRIPT" || { echo "error: android host patch did not apply to $GMP_SCRIPT" >&2; exit 1; }
grep -q -- '--disable-assembly' "$GMP_SCRIPT" || { echo "error: --disable-assembly patch did not apply to $GMP_SCRIPT" >&2; exit 1; }
echo "crosstool-NG GMP patch applied."
