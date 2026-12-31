#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Run in a fresh checkout. Only a verified upstream main build may advance metrics.
set -euo pipefail
test "$GITHUB_REPOSITORY" = carstenartur/document-core
test "$GITHUB_REF" = refs/heads/main
test "$(git rev-parse HEAD)" = "$GITHUB_SHA"
source_dir="$RUNNER_TEMP/metrics"
python3 - "$source_dir/summary.json" "$GITHUB_SHA" <<'PY'
import json
import sys
from pathlib import Path
if json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))["commit"] != sys.argv[2]:
    raise SystemExit("Measurements belong to another commit")
PY

if git ls-remote --exit-code origin refs/heads/metrics >/dev/null; then
    git fetch --no-tags --depth=1 origin refs/heads/metrics
    git switch -c metrics FETCH_HEAD
else
    test "$?" = 2
    git switch --orphan metrics
fi

for name in lines branches tests cpd spotbugs summary; do
    cp "$source_dir/$name.json" "$name.json"
    git add -- "$name.json"
done
if git diff --cached --quiet; then exit 0; fi
if [[ "$(git ls-remote --exit-code origin refs/heads/main | cut -f1)" != "$GITHUB_SHA" ]]; then
    echo 'Skipping metrics from a superseded main build.'
    exit 0
fi
git -c user.name='github-actions[bot]' -c user.email='41898282+github-actions[bot]@users.noreply.github.com' \
    commit -m "Measure Document Core at $GITHUB_SHA"
git push origin HEAD:refs/heads/metrics
