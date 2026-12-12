#!/usr/bin/env bash
# Atualiza backend, agente e web na VPS pela chave SSH restrita (deploy-geomis.sh <app> <tag>).
# Usado pelo job de deploy do images.yml. Variáveis: SSH_KEY, KNOWN_HOSTS, TARGET (usuario@host), TAG.
#
# A conexão à porta 22 às vezes não completa a partir de um executor do GitHub (timeout).
# Por isso: uma conexão só, reaproveitada para os três apps, e novas tentativas com espera crescente.
# Só repete erro de SSH (código 255); erro do deploy em si (rollout falhou etc.) não é repetido.
set -uo pipefail

if [ -z "${SSH_KEY:-}" ]; then
  echo "::warning::Segredo VPS_SSH_KEY não configurado: imagens publicadas, deploy na VPS pulado."
  exit 0
fi

mkdir -p ~/.ssh
chmod 700 ~/.ssh
printf '%s\n' "$SSH_KEY" > ~/.ssh/id_ed25519
printf '%s\n' "$KNOWN_HOSTS" > ~/.ssh/known_hosts
chmod 600 ~/.ssh/id_ed25519

SSH_OPTS=(
  -o BatchMode=yes
  -o ConnectTimeout=15
  -o ConnectionAttempts=2
  -o ServerAliveInterval=15
  -o ServerAliveCountMax=8
  -o ControlMaster=auto
  -o ControlPath="$HOME/.ssh/cm-%C"
  -o ControlPersist=10m
)
MAX_TENTATIVAS=6

ip_do_executor() {
  curl -fsS --max-time 5 https://api.ipify.org 2>/dev/null || echo "desconhecido"
}

deploy_app() {
  local app=$1 tentativa=1 espera=10 code
  while :; do
    ssh "${SSH_OPTS[@]}" "$TARGET" "$app $TAG" && return 0
    code=$?
    if [ "$code" -ne 255 ]; then
      echo "::error::Deploy de $app falhou na VPS (código $code). Não é problema de conexão: veja o log acima."
      return "$code"
    fi
    if [ "$tentativa" -ge "$MAX_TENTATIVAS" ]; then
      echo "::error::Sem conexão SSH com a VPS depois de $MAX_TENTATIVAS tentativas (IP deste executor: $(ip_do_executor))."
      return "$code"
    fi
    echo "::warning::SSH falhou ao atualizar $app (tentativa $tentativa/$MAX_TENTATIVAS). Nova tentativa em ${espera}s."
    sleep "$espera"
    tentativa=$((tentativa + 1))
    espera=$((espera * 2 > 60 ? 60 : espera * 2))
  done
}

status=0
for app in backend agent web; do
  echo "::group::$app → $TAG"
  deploy_app "$app" || status=$?
  echo "::endgroup::"
  [ "$status" -ne 0 ] && break
done

ssh "${SSH_OPTS[@]}" -O exit "$TARGET" >/dev/null 2>&1 || true
exit "$status"
