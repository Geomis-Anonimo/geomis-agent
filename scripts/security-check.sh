#!/usr/bin/env bash
# Verificação de vulnerabilidades (CVEs) de todo o projeto.
# Rode antes de cada deploy e sempre que atualizar dependências.
set -euo pipefail
cd "$(dirname "$0")/.."

fail=0
step() { printf "\n\033[1m== %s ==\033[0m\n" "$1"; }

step "npm audit: agent"
(cd agent && npm audit --audit-level=moderate) || fail=1

step "npm audit: web"
(cd web && npm audit --audit-level=moderate) || fail=1

step "OWASP Dependency-Check: backend (Java)"
# Recomendado: defina NVD_API_KEY (gratuita em https://nvd.nist.gov/developers/request-an-api-key)
(cd backend && mvn -q org.owasp:dependency-check-maven:check \
  -DfailBuildOnCVSS=7 ${NVD_API_KEY:+-DnvdApiKey=$NVD_API_KEY}) || fail=1

if command -v trivy >/dev/null 2>&1; then
  step "Trivy: imagens Docker"
  docker compose build
  for img in geomis-backend geomis-agent geomis-web postgres:16-alpine evoapicloud/evolution-api:v2.3.7; do
    trivy image --severity HIGH,CRITICAL --ignore-unfixed --exit-code 1 "$img" || fail=1
  done
else
  echo -e "\nTrivy não instalado: pulei a varredura das imagens. Instale em https://trivy.dev"
fi

if [ "$fail" -ne 0 ]; then
  echo -e "\n\033[31mForam encontradas vulnerabilidades. Corrija antes do deploy.\033[0m"
  exit 1
fi
echo -e "\n\033[32mNenhuma vulnerabilidade relevante encontrada.\033[0m"
