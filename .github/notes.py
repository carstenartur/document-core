# SPDX-License-Identifier: MIT
"""Extract just the selected release, preserving Markdown."""
from pathlib import Path
import sys
import re


def notes(version, changelog):
    parts = re.split(r'^## ' + re.escape(version) + r'[ \t]*$', changelog, flags=re.M)
    if len(parts) != 2:
        raise ValueError('Expected exactly one release heading')
    body = re.split(r'^## ', parts[1], maxsplit=1, flags=re.M)[0].strip()
    if not body:
        raise ValueError('Missing release notes')
    return body


if __name__ == '__main__':
    print(notes(sys.argv[1], Path('CHANGELOG.md').read_text()))
