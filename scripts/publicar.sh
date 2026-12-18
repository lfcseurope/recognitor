#!/usr/bin/env bash
# Publica o conteúdo aprovado (padrão: só commit; push e PR exigem permissão no repositório).
# Uso: scripts/publicar.sh <caminho> --mensagem <texto> [--modo commit|push|pr]
set -euo pipefail
[ $# -ge 3 ] || { sed -n '3p' "$0" | cut -c3- >&2; exit 64; }
exec "$(dirname "$(readlink -f "$0")")/../bin/recognitor" publicar "$@"
