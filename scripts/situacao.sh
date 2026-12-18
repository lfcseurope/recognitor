#!/usr/bin/env bash
# Mostra o que já foi feito no projeto: aprovação, última revisão, correção e publicação.
# Uso: scripts/situacao.sh <caminho> [--json]
set -euo pipefail
[ $# -ge 1 ] || { sed -n '3p' "$0" | cut -c3- >&2; exit 64; }
exec "$(dirname "$(readlink -f "$0")")/../bin/recognitor" situacao "$@"
