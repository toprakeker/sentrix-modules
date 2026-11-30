#!/usr/bin/env bash
# Boot test of a converted grim module on a throwaway Paper server (no players needed).
# Usage: smoke-test.sh <paper-template-dir> <Sentrix-core.jar> <sentrix-module-grim-embedded-*.jar> [port]
# The template dir needs paper.jar (+ libraries/, versions/, cache/ from an earlier start, optional). A fresh server dir
# is created next to it (smoke-<pid>), started, checked over RCON, stopped and deleted (KEEP=1 keeps it).
# Env: JAVA (default: java), XMX (default 1G), GRIMAC_PLUGIN=<jar> also installs the GrimAC plugin (bridge-mode test).
# Prints "SMOKE PASS" or "SMOKE FAIL: <reasons>" as the last line; exit code 0/1.
set -uo pipefail
TPL=$(cd "${1:?template dir}" && pwd); CORE=$(realpath "${2:?core jar}"); MOD=$(realpath "${3:?module jar}")
PORT=${4:-26950}; RPORT=$((PORT + 1)); PASS=smoke$RANDOM
JAVA=${JAVA:-java}; XMX=${XMX:-1G}
DIR="$(dirname "$TPL")/smoke-$$"
fails=()
note() { echo "[smoke] $*"; }

mkdir -p "$DIR/plugins/Sentrix/modules"
for x in paper.jar libraries versions cache; do [ -e "$TPL/$x" ] && cp -r "$TPL/$x" "$DIR/"; done
echo "eula=true" > "$DIR/eula.txt"
cat > "$DIR/server.properties" <<EOF
server-port=$PORT
enable-rcon=true
rcon.port=$RPORT
rcon.password=$PASS
online-mode=false
level-type=minecraft\:flat
generate-structures=false
spawn-protection=0
white-list=false
view-distance=4
simulation-distance=4
query.port=$PORT
management-server-port=0
EOF
cp "$CORE" "$DIR/plugins/"
cp "$MOD" "$DIR/plugins/Sentrix/modules/"
[ -n "${GRIMAC_PLUGIN:-}" ] && cp "$GRIMAC_PLUGIN" "$DIR/plugins/"

rcon() {
  python3 - "$RPORT" "$PASS" "$1" <<'PY'
import socket, struct, sys
port, pw, cmd = int(sys.argv[1]), sys.argv[2], sys.argv[3]
s = socket.create_connection(("127.0.0.1", port), timeout=15)
def send(i, t, body):
    b = body.encode() + b"\0\0"
    s.sendall(struct.pack("<iii", len(b) + 8, i, t) + b)
def recv():
    hdr = b""
    while len(hdr) < 4:
        hdr += s.recv(4 - len(hdr))
    n = struct.unpack("<i", hdr)[0]
    data = b""
    while len(data) < n:
        data += s.recv(n - len(data))
    return data[8:-2].decode("utf-8", "replace")
send(1, 3, pw); recv()
send(2, 2, cmd); print(recv())
PY
}

cd "$DIR"
if command -v systemd-run >/dev/null && systemd-run --user --scope --quiet true 2>/dev/null; then
  setsid nohup systemd-run --user --scope --quiet -p MemoryMax=1600M nice -n 10 \
    "$JAVA" -Xmx"$XMX" -jar paper.jar --nogui > console.log 2>&1 < /dev/null &
else
  setsid nohup nice -n 10 "$JAVA" -Xmx"$XMX" -jar paper.jar --nogui > console.log 2>&1 < /dev/null &
fi
note "server dir $DIR, port $PORT"
pid=""
for i in $(seq 1 240); do
  sleep 1
  if [ -z "$pid" ]; then
    for p in $(pgrep -x java); do
      [ "$(readlink /proc/$p/cwd 2>/dev/null)" = "$DIR" ] && pid=$p
    done
  fi
  grep -q 'Done (' console.log 2>/dev/null && break
  if [ -n "$pid" ] && ! kill -0 "$pid" 2>/dev/null; then break; fi
done
if ! grep -q 'Done (' console.log; then
  fails+=("server did not finish starting")
else
  note "started (pid $pid)"
  sleep 3
  PLUGINS=$(rcon "plugins" 2>&1); note "/plugins -> $(echo "$PLUGINS" | tr '\n' ' ' | sed 's/§.//g')"
  echo "$PLUGINS" | grep -q 'Sentrix' || fails+=("/plugins does not list Sentrix")
  if [ -z "${GRIMAC_PLUGIN:-}" ]; then
    echo "$PLUGINS" | grep -qi 'GrimAC' && fails+=("/plugins lists GrimAC")
    VER=$(rcon "grim version" 2>&1); note "/grim version -> $(echo "$VER" | tr '\n' ' ' | sed 's/§.//g' | cut -c1-200)"
    echo "$VER" | grep -qi 'unknown command' && fails+=("/grim is not registered")
    HELP=$(rcon "grim help" 2>&1); note "/grim help -> $(echo "$HELP" | tr '\n' ' ' | sed 's/§.//g' | cut -c1-200)"
    sleep 2
    grep -q 'Embedded GrimAC .* is running inside Sentrix' console.log || fails+=("no 'Embedded GrimAC ... running' line")
    grep -q 'Grim flags -> suspicion score' console.log || fails+=("bridge to the embedded Grim not attached")
  else
    grep -q 'Grim bridge active (GrimAC plugin' console.log || fails+=("bridge mode did not attach to the GrimAC plugin")
  fi
  MODS=$(rcon "sentrix modules" 2>&1); note "/sentrix modules -> $(echo "$MODS" | tr '\n' ' ' | sed 's/§.//g' | cut -c1-200)"
  rcon "stop" > /dev/null 2>&1
  for i in $(seq 1 90); do
    sleep 1
    [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null || break
  done
  if [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null; then
    fails+=("server did not exit within 90 s after stop")
    kill -9 "$pid" 2>/dev/null
  fi
  if [ -z "${GRIMAC_PLUGIN:-}" ]; then
    grep -q 'Embedded GrimAC stopped' console.log || fails+=("no 'Embedded GrimAC stopped' line at shutdown")
  fi
fi
# Every ERROR/SEVERE line, and warnings that name Grim/Sentrix/PacketEvents
ERRS=$(grep -E 'ERROR\]|SEVERE' console.log | grep -v 'No key layers in MapLike' || true)
WARNS=$(grep -E 'WARN\]' console.log | grep -iE 'grim|sentrix|packetevents' || true)
[ -n "$ERRS" ] && { note "error lines:"; echo "$ERRS" | head -30; fails+=("$(echo "$ERRS" | wc -l) ERROR line(s) in the log"); }
[ -n "$WARNS" ] && { note "grim/sentrix warnings:"; echo "$WARNS" | head -30; }
note "grim/sentrix log lines:"; grep -iE 'sentrix|grim' console.log | grep -vE 'WARN\]|ERROR\]' | head -40
[ -n "$pid" ] && kill -0 "$pid" 2>/dev/null && kill -9 "$pid"
cd /
if [ "${KEEP:-0}" = 1 ]; then note "kept $DIR"; else rm -rf "$DIR"; fi
if [ ${#fails[@]} -eq 0 ]; then echo "SMOKE PASS"; exit 0; fi
echo "SMOKE FAIL: $(IFS='; '; echo "${fails[*]}")"; exit 1
