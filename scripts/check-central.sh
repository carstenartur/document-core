#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Read-only check after publication, also safe to repeat independently.
set -euo pipefail
version=${1:?version}
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
base="https://repo.maven.apache.org/maven2/io/github/carstenartur"
for attempt in {1..30}; do
    if curl -fsS --max-time 20 "$base/document-bom/$version/document-bom-$version.pom" -o "$tmp/bom"; then
        break
    fi
    sleep 20
done
test -s "$tmp/bom"
cp -R examples/external-writer "$tmp/client"
python3 - "$tmp" "$version" <<'PY'
from pathlib import Path
import sys
import xml.etree.ElementTree as ET
folder, version = Path(sys.argv[1]), sys.argv[2]
names = [d.findtext('{*}artifactId') for d in ET.parse(folder/'bom').findall('{*}dependencyManagement/{*}dependencies/{*}dependency')]
if len(set(names)) != 11:
    raise ValueError('Expected eleven libraries')
deps = ''.join(f'<dependency><groupId>io.github.carstenartur</groupId><artifactId>{n}</artifactId></dependency>' for n in names)
(folder/'pom.xml').write_text(f'''<project><modelVersion>4.0.0</modelVersion><groupId>example</groupId>
<artifactId>central-check</artifactId><version>1</version>
<dependencyManagement><dependencies><dependency><groupId>io.github.carstenartur</groupId>
<artifactId>document-bom</artifactId><version>{version}</version><type>pom</type><scope>import</scope>
</dependency></dependencies></dependencyManagement><dependencies>{deps}</dependencies></project>''')
PY
mvn -B -ntp -C -Dmaven.repo.local="$tmp/m2" -f "$tmp/pom.xml" \
    org.apache.maven.plugins:maven-dependency-plugin:3.11.0:build-classpath -Dmdep.outputFile="$tmp/deps"
mvn -B -ntp -C -Dmaven.repo.local="$tmp/m2" -Ddocument.version="$version" -f "$tmp/client/pom.xml" clean package
java -cp "$tmp/client/target/external-writer-1.0.jar:$(cat "$tmp/deps")" com.example.summary.Check
if [[ -d target/repository ]]; then
    find target/repository -type f \( -name '*.pom' -o -name "*-$version.jar" \) -print0 |
        while IFS= read -r -d '' file; do cmp "$file" "$tmp/m2/${file#target/repository/}"; done
fi
