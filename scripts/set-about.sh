#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Run once from an authenticated maintainer's machine. Preserve unrelated topics.
set -euo pipefail
gh repo edit carstenartur/document-core \
  --description 'Shared Java 21 libraries for document processing, rendering, conversion and printing. Modular streaming architecture for AFP, PostScript, PDF, SVG, PCL, IPP and more.' \
  --add-topic java,document-processing,document-conversion,document-rendering,printing,print-server,afp,postscript,pdf,svg,pcl,ipp,pwg-raster,xsl-fo,teavm,webassembly,maven,imageio,streaming,mit-license
