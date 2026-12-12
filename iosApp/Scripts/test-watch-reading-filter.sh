#!/bin/bash
# Filtro de leitura do relógio (sem Xcode e sem o SDK Veepoo).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"
OUT="$(mktemp "${TMPDIR:-/tmp}/wrf-test.XXXXXX")"
swiftc -parse-as-library -o "$OUT" \
  iosApp/Next2UPaciente/WatchReadingFilter.swift \
  iosApp/Scripts/test-watch-reading-filter.swift
"$OUT"
rm -f "$OUT"
