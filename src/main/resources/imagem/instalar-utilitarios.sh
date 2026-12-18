#!/usr/bin/env bash
# Instala a última versão de cada um dos 7 utilitários e baixa tudo que a análise precisa sem rede.
set -euo pipefail
OPT=/opt/recognitor
mkdir -p "$OPT/regras" /opt/ferramentas
cd /tmp

# A última versão publicada no GitHub; $2 é a expressão do arquivo a baixar.
ultima() {
  local repo=$1 padrao=$2 json
  json=$(curl -fsSL "https://api.github.com/repos/$repo/releases/latest")
  VERSAO=$(jq -r .tag_name <<<"$json")
  URL=$(jq -r --arg p "$padrao" '.assets[].browser_download_url | select(test($p))' <<<"$json" | head -1)
  [ -n "$URL" ] || { echo "sem arquivo $padrao em $repo $VERSAO" >&2; exit 1; }
}

# Semgrep (PyPI)
pipx install semgrep
SEMGREP=$(semgrep --version)

# Trivy
ultima aquasecurity/trivy 'Linux-64bit\.tar\.gz$'; TRIVY=${VERSAO#v}
curl -fsSL "$URL" | tar -xz -C /usr/local/bin trivy

# Bearer
ultima Bearer/bearer 'linux_amd64\.tar\.gz$'; BEARER=${VERSAO#v}
curl -fsSL "$URL" | tar -xz -C /usr/local/bin bearer

# TruffleHog
ultima trufflesecurity/trufflehog 'linux_amd64\.tar\.gz$'; TRUFFLEHOG=${VERSAO#v}
curl -fsSL "$URL" | tar -xz -C /usr/local/bin trufflehog

# PMD
ultima pmd/pmd 'pmd-dist-.*-bin\.zip$'; PMD=${VERSAO#pmd_releases/}
curl -fsSL -o pmd.zip "$URL" && unzip -q pmd.zip -d /opt/ferramentas && rm pmd.zip
ln -s /opt/ferramentas/pmd-bin-*/bin/pmd /usr/local/bin/pmd

# SpotBugs (o sucessor do FindBugs)
ultima spotbugs/spotbugs 'spotbugs-[0-9.]+\.tgz$'; SPOTBUGS=$VERSAO
curl -fsSL "$URL" | tar -xz -C /opt/ferramentas
ln -s /opt/ferramentas/spotbugs-*/bin/spotbugs /usr/local/bin/spotbugs
chmod +x /opt/ferramentas/spotbugs-*/bin/spotbugs

# Checkstyle, e a configuração do Recognitor derivada do google_checks.xml da mesma versão
ultima checkstyle/checkstyle 'checkstyle-.*-all\.jar$'; CHECKSTYLE=${VERSAO#checkstyle-}
curl -fsSL -o /opt/ferramentas/checkstyle.jar "$URL"
printf '#!/bin/sh\nexec java -jar /opt/ferramentas/checkstyle.jar "$@"\n' > /usr/local/bin/checkstyle
chmod +x /usr/local/bin/checkstyle
curl -fsSL "https://raw.githubusercontent.com/checkstyle/checkstyle/$VERSAO/src/main/resources/google_checks.xml" \
  | python3 "$OPT/checkstyle-recognitor.py" > "$OPT/checkstyle-recognitor.xml"

# O que a análise precisa sem rede: regras do Semgrep e as bases do Trivy
curl -fsSL "https://semgrep.dev/c/p/default" -o "$OPT/regras/semgrep-default.yml"
trivy image --download-db-only --no-progress
trivy image --download-java-db-only --no-progress
# A revisão roda com o usuário do dono, não como root: a base do Trivy precisa ser legível e gravável por ele.
chmod -R a+rwX "$TRIVY_CACHE_DIR"

jq -n --arg semgrep "$SEMGREP" --arg trivy "$TRIVY" --arg bearer "$BEARER" --arg trufflehog "$TRUFFLEHOG" \
  --arg checkstyle "$CHECKSTYLE" --arg pmd "$PMD" --arg spotbugs "$SPOTBUGS" \
  '{semgrep:$semgrep, trivy:$trivy, bearer:$bearer, trufflehog:$trufflehog, checkstyle:$checkstyle, pmd:$pmd, spotbugs:$spotbugs}' \
  > "$OPT/versoes.json"
cat "$OPT/versoes.json"
