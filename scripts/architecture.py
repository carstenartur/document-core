# SPDX-License-Identifier: MIT
"""Validate the public release JARs and their declared dependency graph."""
import os
from pathlib import Path
import subprocess
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
SCRIPTS = ROOT / "scripts"
GROUP = "io/github/carstenartur/document/"
VERSION = ET.parse(ROOT / "pom.xml").findtext("{*}version")
# Intentional alpha migrations from document.print, including their nested types.
MOVES = {'Pcl5e':'pcl5e', 'IppPrinter':'ipp', 'PwgRaster':'pwg'}
OUTPUT = 'spi.DocumentOutput'
ALLOWED = {
    ('desktop', 'raster.RasterSource', 'desktop.PrintRaster$Session'),
    ('fo', OUTPUT, 'fo.FoOutput'),
    ('pdf', OUTPUT, 'pdf.PdfOutput'),
    ('svg', OUTPUT, 'svg.SvgOutput'),
    ('pwg', OUTPUT, 'pwg.PwgOutput'),
}

def services(providers):
    prefix = GROUP.replace('/', '.')
    expected = {('META-INF/services/' + prefix + spi, prefix + provider): module
                for module, spi, provider in ALLOWED}
    check(providers == expected, 'Unexpected service change: '
          + str(sorted(set(expected.items()) ^ set(providers.items()))))

# api-embedded.txt comes from the embedded document-core-0.1.0-alpha.2-SNAPSHOT
# in AFP 284048e30ce73cfcfd02df32cff76237a23f9cab. Regenerate it with
# java --class-path "$old" scripts/ApiSurface.java "$old" > scripts/api-embedded.txt
def api(jars):
    cmd = ['java', '--class-path', os.pathsep.join(map(str, jars)),
           SCRIPTS / 'ApiSurface.java', *jars]
    return subprocess.check_output(cmd, text=True, encoding='utf-8')

def compatible(old, new):
    # Descriptors use slashes, owners use dots. Only apply the approved changes
    # to the historical signatures, so a missing moved method still fails.
    check(old.strip(), 'Empty baseline')
    for name, package in MOVES.items():
        for sep in ('/', '.'):
            old = old.replace('print' + sep + name, package + sep + name)
    removed = sorted(set(old.splitlines()) - set(new.splitlines()))
    check(not removed, 'Removed public API:\n' + '\n'.join(removed))


EDGES = dict(core=[], render=['core'], analysis=['core', 'render'],
             pdf=['core', 'render'], svg=['core'], fo=['core'], print=['core'],
             pcl=['core', 'render', 'print'], pwg=['core', 'render'], ipp=['pwg'],
             desktop=['core', 'render', 'analysis', 'pdf'])


def check(condition, message):
    if not condition:
        raise ValueError(message)


def visit(module, edges, path=()):
    check(module not in path, 'Dependency cycle: ' + ' -> '.join((*path, module)))
    for dep in edges[module]:
        visit(dep, edges, (*path, module))


def claim(owners, key, module):
    check(key not in owners, f'Duplicate {key} in {owners.get(key)} and {module}')
    owners[key] = module


def inspect(jar, module, classes, packages, providers):
    with zipfile.ZipFile(jar) as archive:
        check(archive.read('META-INF/LICENSE') == (ROOT / 'LICENSE').read_bytes(), f'Missing MIT notice in {jar}')
        for name in archive.namelist():
            if name.endswith('.class'):
                check(name.startswith(GROUP), f'Foreign class in {jar}: {name}')
                claim(classes, name, module)
                package = name.rsplit('/', 1)[0]
                check(packages.setdefault(package, module) == module, 'Split package: ' + package)
            if name.startswith('META-INF/services/') and not name.endswith('/'):
                for line in archive.read(name).decode().splitlines():
                    provider = line.partition('#')[0].strip()
                    if provider:
                        claim(providers, (name, provider), module)


def bytecode(jars):
    # jdeps reports actual references, including undeclared or unresolved imports.
    owners = {jar.name: module for module, jar in jars.items()}
    out = subprocess.check_output(['jdeps', '--multi-release', '21', '-s', *jars.values()], text=True)
    seen = set()
    for line in out.splitlines():
        if ' -> ' not in line:
            continue
        source, target = line.strip().split(' -> ')
        module = owners[Path(source).name]
        seen.add(module)
        allowed = ['java.base', *EDGES[module]]
        if module == 'desktop':
            allowed.append('java.desktop')
        if module == 'ipp':
            allowed.append('java.net.http')
        check(owners.get(Path(target).name, target) in allowed, 'Forbidden dependency: ' + line)
    check(seen == set(jars), 'Missing jdeps report: ' + str(set(jars) - seen))


def main():
    jars, classes, packages, providers = {}, {}, {}, {}
    for module, deps in EDGES.items():
        visit(module, EDGES)
        artifact = 'document-' + module
        folder = ROOT / artifact
        pom = ET.parse(folder / 'pom.xml')
        actual = [(dep.findtext('{*}groupId'), dep.findtext('{*}artifactId'))
                  for dep in pom.findall('{*}dependencies/{*}dependency')
                  if dep.findtext('{*}scope') != 'test']
        expected = [('io.github.carstenartur', 'document-' + dep) for dep in deps]
        check(sorted(actual) == sorted(expected), f'{artifact} dependencies changed: {actual}')
        jars[module] = folder / 'target' / f'{artifact}-{VERSION}.jar'
        inspect(jars[module], module, classes, packages, providers)
    services(providers)
    for (_, provider), module in providers.items():
        check(classes.get(provider.replace('.', '/') + '.class') == module,
              'Missing or misplaced provider: ' + provider)
    bytecode(jars)
    compatible((SCRIPTS / 'api-embedded.txt').read_text(encoding='utf-8'), api(list(jars.values())))
    print(f'Checked {len(jars)} libraries, {len(classes)} classes and {len(providers)} providers')


if __name__ == '__main__':
    main()
