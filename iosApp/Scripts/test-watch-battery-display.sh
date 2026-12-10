#!/bin/bash
# Testes unitários da bateria do relógio exibida ao paciente (sem Xcode).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"
OUT="$(mktemp "${TMPDIR:-/tmp}/wbd-test.XXXXXX")"
swiftc -parse-as-library -o "$OUT" \
  iosApp/Next2UPaciente/WatchBatteryDisplay.swift \
  iosApp/Scripts/test-watch-battery-display.swift
"$OUT"
rm -f "$OUT"
