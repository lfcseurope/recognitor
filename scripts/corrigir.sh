#!/usr/bin/env bash
# Entrega o último relatório reprovado a um agente para corrigir (padrão: IA local).
# Uso: scripts/corrigir.sh <caminho> [--agente local|claude|codex|agy] [--relatorio <pasta>]
set -euo pipefail
[ $# -ge 1 ] || { sed -n '3p' "$0" | cut -c3- >&2; exit 64; }
exec "$(dirname "$(readlink -f "$0")")/../bin/recognitor" corrigir "$@"
