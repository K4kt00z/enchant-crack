#!/usr/bin/env bash
# Runs one harness script in a headless dev client and exits non-zero unless every check passed.
#   scripts/run-harness.sh harness/phase1-smoke.txt                  # fresh singleplayer world
#   scripts/run-harness.sh harness/vanilla-server.txt localhost:25565 # join an existing server
# Needs Xvfb and a software OpenGL driver (Mesa llvmpipe) when there is no display.
set -euo pipefail
cd "$(dirname "$0")/.."
script="$(realpath "${1:?usage: $0 <script.txt>}")"
result=run-harness/harness-result.txt
rm -f "$result"
mkdir -p run-harness

server="${2:-}"
cmd=(./gradlew runHarnessClient "-PharnessScript=$script" "-PharnessServer=$server" --no-configuration-cache)
if [[ -z "${DISPLAY:-}" ]]; then
    LIBGL_ALWAYS_SOFTWARE=1 xvfb-run -a -s "-screen 0 1280x720x24" "${cmd[@]}"
else
    "${cmd[@]}"
fi

if [[ ! -f "$result" ]]; then
    echo "harness: no result file (client crashed or timed out?)" >&2
    exit 2
fi
cat "$result"
grep -q '^RESULT PASS' "$result"
