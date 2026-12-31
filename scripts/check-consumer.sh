#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Exercise the staged build without any sibling checkout or reactor resolution.
set -euo pipefail
staged=$(realpath "${1:-target/repository}")
case "$staged" in *' '*) echo "Use a path without spaces" >&2; exit 2;; esac
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
version=$(basename "$staged"/io/github/carstenartur/document-parent/*)
snapshots=false
if [[ "$version" == *-SNAPSHOT ]]; then snapshots=true; fi
cp -R examples/external-writer "$tmp/client"
cat > "$tmp/settings.xml" <<XML
<settings><profiles><profile><id>candidate</id><repositories>
<repository><id>candidate</id><url>file://$staged/</url>
<releases><checksumPolicy>fail</checksumPolicy></releases><snapshots><enabled>$snapshots</enabled><checksumPolicy>fail</checksumPolicy></snapshots></repository>
</repositories></profile></profiles><activeProfiles><activeProfile>candidate</activeProfile></activeProfiles></settings>
XML
mvn -B -ntp -s "$tmp/settings.xml" -Dmaven.repo.local="$tmp/m2" -Ddocument.version="$version" \
    -f "$tmp/client/pom.xml" clean package
base=io/github/carstenartur
jar="$tmp/m2/$base/document-core/$version/document-core-$version.jar"
cmp "$jar" "$staged/$base/document-core/$version/document-core-$version.jar"
java -cp "$jar:$tmp/client/target/external-writer-1.0.jar" com.example.summary.Check
python3 - "$version" "$tmp" <<'PY'
import sys
from pathlib import Path
v, root = sys.argv[1], Path(sys.argv[2])
(root/'pom.xml').write_text(f'''<project xmlns="http://maven.apache.org/POM/4.0.0">
<modelVersion>4.0.0</modelVersion><groupId>example</groupId><artifactId>svg-consumer</artifactId><version>1</version>
<dependencyManagement><dependencies><dependency><groupId>io.github.carstenartur</groupId><artifactId>document-bom</artifactId>
<version>{v}</version><type>pom</type><scope>import</scope></dependency></dependencies></dependencyManagement>
<dependencies><dependency><groupId>io.github.carstenartur</groupId><artifactId>document-svg</artifactId></dependency></dependencies>
</project>''',encoding='utf-8')
PY
mvn -B -ntp -s "$tmp/settings.xml" -Dmaven.repo.local="$tmp/m2" -f "$tmp/pom.xml" \
  org.apache.maven.plugins:maven-dependency-plugin:3.11.0:build-classpath -Dmdep.outputFile="$tmp/deps"
python3 - "$tmp/deps" "$version" <<'PY'
import sys
from pathlib import Path
v, root = sys.argv[2], Path(sys.argv[1])
actual=sorted(Path(s).name for s in root.read_text().strip().split(':'))
expected=[f'document-{m}-{v}.jar' for m in ['core','svg']]
if actual!=expected: raise SystemExit(f'Unexpected SVG dependency set {actual}')
print('Isolated SVG consumer',actual)
PY
