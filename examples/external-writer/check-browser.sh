#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
set -euo pipefail
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
runner=(java -cp "$1:$2:$3" org.teavm.cli.TeaVMRunner)
main=com.example.summary.BrowserCheck
"${runner[@]}" --js-module-type es2015 -m -d "$out" -f summary.mjs "$main"
"${runner[@]}" -t wasm-gc -m -d "$out" -f summary.wasm "$main"
python3 - "$3" "$out" <<'PY'
import os
import sys
from pathlib import Path
from zipfile import ZipFile
core, = [Path(jar) for jar in sys.argv[1].split(os.pathsep) if Path(jar).match('teavm-core-*.jar')]
with ZipFile(core) as archive:
    loader = archive.read('org/teavm/backend/wasm/wasm-gc-module-runtime.js')
Path(sys.argv[2], 'runtime.mjs').write_bytes(loader)
PY
cd "$out"
node --input-type=module -e 'import {main} from "./summary.mjs"; await main([])' | grep -Fx SUMMARY_OK
node --input-type=module -e 'import {load} from "./runtime.mjs"; const m=await load("./summary.wasm"); await m.exports.main([])' | grep -Fx SUMMARY_OK
