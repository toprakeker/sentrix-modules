#!/usr/bin/env bash
# Turn an official GrimAC release into the Sentrix module jar sentrix-module-grim-embedded-<grimversion>.jar.
#
#   tools/grim-convert/convert.sh latest                  newest GrimAC Bukkit release on Modrinth
#   tools/grim-convert/convert.sh 2.3.75-e457d55          a Modrinth version number
#   tools/grim-convert/convert.sh path/to/grimac-bukkit-*.jar
#
# Steps: download (sha512 checked) -> GrimConvert convert (rules R1-R6, RULES.md) -> Gradle build of
# modules/grim-embedded with the payload -> GrimConvert verify against Paper server dirs (PAPER_DIRS) ->
# optional boot test (SMOKE=1). Fails loudly (exit != 0, "CONVERT FAILED: [rule] ...") when upstream changed too much.
#
# Env:
#   JAVA25        java 24+ for the converter (default: first of /usr/lib/jvm/java-2[5-9]*, then `java`)
#   PAPER_DIRS    colon-separated Paper server dirs with libraries/ + versions/ for the link check (optional)
#   SMOKE=1       boot test on a throwaway server: SMOKE_HOST (ssh target, empty = this machine),
#                 SMOKE_TEMPLATE (Paper dir with paper.jar [+libraries/versions/cache]), SMOKE_JAVA, SMOKE_PORT,
#                 SMOKE_DIR (remote working dir, default ~/sentrix-test/grim-embedded),
#                 SENTRIX_JAR (required for SMOKE=1: the Sentrix core jar to boot with, 0.1.3 or newer)
# Output: tools/grim-convert/out/sentrix-module-grim-embedded-<grimversion>.jar (+ .report.txt)
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$HERE/../.." && pwd)
WHAT=${1:?usage: convert.sh latest|<modrinth version>|<grimac-bukkit.jar>}
CACHE="$HERE/cache"; OUT="$HERE/out"; PAYDIR="$ROOT/modules/grim-embedded/payload"
mkdir -p "$CACHE" "$OUT" "$PAYDIR"

if [ -z "${JAVA25:-}" ]; then
  for j in /usr/lib/jvm/java-2[5-9]*/bin/java /usr/lib/jvm/jdk-2[5-9]*/bin/java; do [ -x "$j" ] && { JAVA25=$j; break; }; done
  JAVA25=${JAVA25:-java}
fi
"$JAVA25" -version 2>&1 | head -1 | grep -qE '"(2[4-9]|[3-9][0-9])' || { echo "need Java 24+ for the converter (set JAVA25)"; exit 3; }

# 1. source jar
if [ -f "$WHAT" ]; then
  SRC=$(realpath "$WHAT")
else
  echo "== looking up GrimAC '$WHAT' on Modrinth"
  META=$(curl -fsS 'https://api.modrinth.com/v2/project/grimac/version?loaders=%5B%22bukkit%22%5D') || { echo "Modrinth API unreachable"; exit 4; }
  read -r URL FILE SHA512 VER < <(python3 -c '
import json, sys
want = sys.argv[1]
vs = [v for v in json.loads(sys.stdin.read()) if "bukkit" in v["loaders"] or "paper" in v["loaders"]]
vs.sort(key=lambda v: v["date_published"], reverse=True)
pick = vs[0] if want == "latest" else next((v for v in vs if v["version_number"] == want), None)
if not pick:
    sys.exit("no GrimAC Bukkit version " + want + " on Modrinth")
f = next((f for f in pick["files"] if f["primary"]), pick["files"][0])
print(f["url"], f["filename"], f["hashes"]["sha512"], pick["version_number"])
' "$WHAT" <<< "$META")
  SRC="$CACHE/$FILE"
  if [ ! -f "$SRC" ]; then
    echo "== downloading $FILE"
    curl -fsSL -o "$SRC.part" "$URL"
    mv "$SRC.part" "$SRC"
  fi
  echo "$SHA512  $SRC" | sha512sum -c --quiet - || { echo "sha512 mismatch for $SRC"; rm -f "$SRC"; exit 5; }
fi

# 2. convert
GV=$(unzip -p "$SRC" plugin.yml | sed -n "s/^version:[ ]*['\"]\{0,1\}\([^'\"]*\)['\"]\{0,1\}[ ]*$/\1/p" | head -1)
[ -n "$GV" ] || { echo "CONVERT FAILED: [R1 descriptor] cannot read the version from plugin.yml"; exit 2; }
PAY="$PAYDIR/grimac-payload-$GV.jar"
REPORT="$OUT/sentrix-module-grim-embedded-$GV.report.txt"
echo "== converting GrimAC $GV"
"$JAVA25" "$HERE/GrimConvert.java" convert "$SRC" "$PAY" | tee "$REPORT"

# 3. build the module jar
REL=${PAY#"$ROOT/"}
echo "== building modules/grim-embedded"
(cd "$ROOT" && ./gradlew -q :modules:grim-embedded:build "-PgrimPayload=$REL" "-PgrimVersion=$GV")
JAR="$ROOT/modules/grim-embedded/build/libs/sentrix-module-grim-embedded-$GV.jar"
[ -f "$JAR" ] || { echo "build produced no $JAR"; exit 6; }
rm -f "$OUT/$(basename "$JAR")"

# 4. link check against real servers
if [ -n "${PAPER_DIRS:-}" ]; then
  IFS=: read -r -a DIRS <<< "$PAPER_DIRS"
  echo "== verifying against ${DIRS[*]}"
  "$JAVA25" "$HERE/GrimConvert.java" verify "$PAY" "$JAR" "${DIRS[@]}" | tee -a "$REPORT"
else
  echo "== link check skipped (set PAPER_DIRS)" | tee -a "$REPORT"
fi

# 5. boot test
if [ "${SMOKE:-0}" = 1 ]; then
  # the Sentrix core jar to boot with (Modrinth or the Sentrix GitHub release)
  CORE=${SENTRIX_JAR:-}
  [ -n "$CORE" ] && [ -f "$CORE" ] || { echo "set SENTRIX_JAR=<Sentrix-<version>.jar> for the boot test"; exit 7; }
  echo "== core jar for the boot test: $(basename "$CORE")"
  TPL=${SMOKE_TEMPLATE:?SMOKE_TEMPLATE (Paper template dir) required}
  echo "== boot test on ${SMOKE_HOST:-localhost}"
  if [ -n "${SMOKE_HOST:-}" ]; then
    SD=${SMOKE_DIR:-sentrix-test/grim-embedded}
    ssh -o BatchMode=yes "$SMOKE_HOST" "mkdir -p $SD" < /dev/null
    scp -q "$HERE/smoke-test.sh" "$CORE" "$JAR" "$SMOKE_HOST:$SD/"
    ssh -o BatchMode=yes "$SMOKE_HOST" "cd $SD && JAVA=${SMOKE_JAVA:-java} bash smoke-test.sh $TPL $(basename "$CORE") $(basename "$JAR") ${SMOKE_PORT:-26950}" < /dev/null | tee -a "$REPORT"
  else
    JAVA=${SMOKE_JAVA:-java} bash "$HERE/smoke-test.sh" "$TPL" "$CORE" "$JAR" "${SMOKE_PORT:-26950}" | tee -a "$REPORT"
  fi
  tail -1 "$REPORT" | grep -q 'SMOKE PASS' || { echo "boot test failed, see $REPORT"; exit 8; }
fi
# only a jar that passed every step lands in out/
cp "$JAR" "$OUT/"
echo "== done: $OUT/$(basename "$JAR")"
