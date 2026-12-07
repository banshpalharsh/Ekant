#!/usr/bin/env bash
# Runs the JVM tests of the app's core (GGUF reader, memory planner, engine client) against a
# real llama-server built for this machine from the same llama.cpp commit.
#
#   tests/run-core-tests.sh <path-to-llama.cpp> [path-to-org.json-source]
#
# Needs: JDK 17+, python3 with numpy, cmake, ninja, qpdf, LibreOffice, and
#   pip install reportlab fpdf2 python-docx python-pptx openpyxl pillow
# org.json source: github.com/stleary/JSON-java
set -euo pipefail
LLAMA=${1:?path to llama.cpp}
JSONSRC=${2:-/tmp/JSON-java/src/main/java}
ROOT=$(cd "$(dirname "$0")/.." && pwd)
WORK=${WORK:-/tmp/localmind-test}
mkdir -p "$WORK"

if [ ! -d "$JSONSRC/org/json" ]; then
  git clone -q --depth 1 https://github.com/stleary/JSON-java /tmp/JSON-java
  JSONSRC=/tmp/JSON-java/src/main/java
fi

# 1. engine for this machine, laid out exactly like on the phone (flat dir, renamed executable)
HOST_TEST=1 BUILD="$WORK/build" OUT="$WORK/engine" "$ROOT/scripts/build-engine.sh" "$LLAMA"

# 2. tiny random-weight model with a real tokenizer
python3 -I "$ROOT/tests/make_tiny_gguf.py" "$LLAMA" "$WORK/tiny.gguf"

# 3. start the engine with the same flags the app uses
PORT=18181
LD_LIBRARY_PATH="$WORK/engine" sh -c 'echo PID:$$; exec "$0" "$@"' "$WORK/engine/libllama_server.so" \
  -m "$WORK/tiny.gguf" --host 127.0.0.1 --port $PORT -c 2048 -t 2 -tb 2 -b 512 -ub 512 -np 1 \
  --jinja --context-shift --cache-reuse 256 --slot-save-path "$WORK/" -a "TinyTest Random" \
  -fa on -ctk q8_0 -ctv q8_0 --no-webui > "$WORK/engine.log" 2>&1 &
trap 'kill %1 2>/dev/null || true' EXIT
for _ in $(seq 1 100); do curl -sf "http://127.0.0.1:$PORT/health" >/dev/null && break; sleep 0.2; done

# 4. compile core + tests and run
rm -rf "$WORK/classes"
javac --release 17 -nowarn -d "$WORK/classes" $(find "$JSONSRC" -name '*.java') \
  $(find "$ROOT"/app/src/main/java/dev/banshpal/localmind/core -name '*.java') \
  "$ROOT"/tests/src/dev/banshpal/localmind/core/*.java
java -cp "$WORK/classes" dev.banshpal.localmind.core.CoreTest "$WORK/tiny.gguf" $PORT "$LLAMA/models"

# 5. file readers against generated PDFs (incl. encrypted), Office files, text
python3 -I "$ROOT/tests/make_test_files.py" "$WORK/files"
java -cp "$WORK/classes" dev.banshpal.localmind.core.FilesTest "$WORK/files"

# 6. chat storage + prompt pipeline (attachments, read-in-parts, trimming) against the engine
java -cp "$WORK/classes" dev.banshpal.localmind.core.ChatTest $PORT "$WORK/chats"
