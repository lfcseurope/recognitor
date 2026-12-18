#!/usr/bin/env bash
# Revisa o projeto com o Recognitor (code review por utilitários, numa imagem nova).
# Uso: scripts/revisar.sh <caminho> [--reusar] [--respeitar-supressoes] [--commit <ref>] [--solicitante <quem>]
set -euo pipefail
[ $# -ge 1 ] || { sed -n '3p' "$0" | cut -c3- >&2; exit 64; }
exec "$(dirname "$(readlink -f "$0")")/../bin/recognitor" "$@"
