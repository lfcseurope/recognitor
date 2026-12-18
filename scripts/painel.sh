#!/usr/bin/env bash
# Abre o painel do projeto no navegador (servidor só em 127.0.0.1, com token por sessão).
# Uso: scripts/painel.sh <caminho> [--porta <n>]
set -euo pipefail
[ $# -ge 1 ] || { sed -n '3p' "$0" | cut -c3- >&2; exit 64; }
exec "$(dirname "$(readlink -f "$0")")/../bin/recognitor" painel "$@"
