#!/usr/bin/env bash
# Checks that the converter refuses simulated upstream changes with the right rule.
# Usage: selftest.sh <grimac-bukkit.jar> <sentrix-module-grim-embedded-*.jar> <paper-server-dir>
set -uo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
J=${JAVA25:-$(ls /usr/lib/jvm/java-2[5-9]*/bin/java 2>/dev/null | head -1)}; J=${J:-java}
SRC=${1:?grim jar}; MOD=${2:?module jar}; PAPER=${3:?paper dir}
W=$(mktemp -d); trap 'rm -rf "$W"' EXIT
"$J" "$HERE/MakeBrokenGrim.java" "$SRC" "$W" || exit 1
ok=0; bad=0
expect() { # <name> <pattern> <output>
  if echo "$3" | grep -q -- "$2"; then echo "PASS $1: $(echo "$3" | grep -m1 -- "$2")"; ok=$((ok+1));
  else echo "FAIL $1: expected '$2'"; echo "$3" | tail -5; bad=$((bad+1)); fi
}
for c in cast command super; do
  out=$("$J" "$HERE/../GrimConvert.java" convert "$W/$c.jar" "$W/$c-out.jar" 2>&1); rc=$?
  case $c in cast) pat='CONVERT FAILED: \[R4';; command) pat='CONVERT FAILED: \[R6';; super) pat='CONVERT FAILED: \[R2';; esac
  [ $rc = 2 ] && [ ! -f "$W/$c-out.jar" ] || pat="exit code 2 and no jar (got rc=$rc)"
  expect "$c" "$pat" "$out"
done
out=$("$J" "$HERE/../GrimConvert.java" convert "$W/hook.jar" "$W/hook-out.jar" 2>&1)
expect "hook (convert passes)" 'convert OK' "$out"
out=$("$J" "$HERE/../GrimConvert.java" verify "$W/hook-out.jar" "$MOD" "$PAPER" 2>&1)
expect "hook (verify)" 'CONVERT FAILED: \[verify hook .*getTextResource' "$out"
echo "selftest: $ok passed, $bad failed"
[ $bad = 0 ]
