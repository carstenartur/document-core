#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Run once from an authenticated maintainer's machine. Preserve unrelated topics.
set -euo pipefail
gh repo edit carstenartur/document-core \
  --description 'Java 21 libraries for streaming document pages, rendering and printing. Shared by AFP and JavaPostScript, with pluggable PDF, SVG, XSL-FO and PWG Raster output.' \
  --add-topic java,document-processing,document-rendering,printing,afp,postscript,pdf,svg,xsl-fo,pcl,pwg-raster,ipp,imageio,teavm,webassembly,maven,plugin-architecture
