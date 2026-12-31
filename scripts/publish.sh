#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Run only from a new checkout of the reviewed main commit in the release job.
set -euo pipefail
test "$GITHUB_REPOSITORY" = carstenartur/document-core
test "$GITHUB_REF" = refs/heads/main
test "$(git rev-parse HEAD)" = "$GITHUB_SHA"
root="$RUNNER_TEMP/release/io/github/carstenartur"
test -d "$root"
versions=$(find "$root/document-parent" -mindepth 1 -maxdepth 1 -type d -printf '%f\n')
[[ "$versions" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-((alpha)|(beta)|(rc))\.[0-9]+)?$ ]]
if git ls-remote --exit-code origin refs/heads/maven >/dev/null; then
    git fetch --no-tags --depth=1 origin refs/heads/maven
    git switch -c maven FETCH_HEAD
else
    test "$?" = 2
    git switch --orphan maven
fi
group=io/github/carstenartur
if [[ -d "$group/document-parent/$versions" ]]; then
    echo "Version $versions already published. A new version is required to publish changes."
    exit 0
fi
mkdir -p "$group"
for src in "$root"/document-*/"$versions"; do
    name=$(basename "$(dirname "$src")")
    [[ "$name" =~ ^document-[a-z]+$ ]]
    dest="$group/$name/$versions"
    test ! -e "$dest"
    mkdir -p "$dest"
    cp -R "$src/." "$dest/"
done
git add "$group"
git -c user.name='github-actions[bot]' -c user.email='41898282+github-actions[bot]@users.noreply.github.com' commit -m "Publish Document Core $versions from $GITHUB_SHA"
git push origin HEAD:refs/heads/maven
