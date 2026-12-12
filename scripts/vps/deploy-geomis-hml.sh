#!/bin/sh
# Homologação da evolução de código (REGRAS.md 18.4). Fica na VPS em ~/deploy-geomis-hml.sh e é o ÚNICO
# comando que a chave SSH da homologação (segredo VPS_HML_SSH_KEY do GitHub) consegue rodar:
#   command="/home/<usuário>/deploy-geomis-hml.sh",restrict ssh-ed25519 AAAA... github-hml-geomis
# Só mexe no namespace geomis-hml.
#   subir hml-<7 caracteres do commit>   banco do zero, imagens novas, tudo no ar
#   desligar                             tudo a zero (o banco temporário some)
set -euf

NS=geomis-hml
REGISTRY=ghcr.io/geomis-anonimo
export KUBECONFIG="${KUBECONFIG:-$HOME/.kube/config}"

uso() { echo "uso: subir hml-<7 caracteres do commit> | desligar" >&2; exit 2; }

desligar() {
  kubectl -n "$NS" scale deploy/backend deploy/agent deploy/web --replicas=0
  kubectl -n "$NS" scale statefulset/postgres --replicas=0
}

set -- ${SSH_ORIGINAL_COMMAND:-}
case "${1:-}" in
  subir)
    [ $# -eq 2 ] || uso
    tag=$2
    echo "$tag" | grep -Eq '^hml-[0-9a-f]{7}$' || { echo "tag invalida: $tag" >&2; exit 2; }
    desligar
    kubectl -n "$NS" wait --for=delete pod -l app=postgres --timeout=120s 2>/dev/null || true
    for app in backend agent web; do
      kubectl -n "$NS" set image "deployment/$app" "$app=$REGISTRY/geomis-hml-$app:$tag"
    done
    kubectl -n "$NS" scale statefulset/postgres --replicas=1
    kubectl -n "$NS" rollout status statefulset/postgres --timeout=3m
    apps="backend web"
    # O agente só sobe se a homologação tiver uma chave de IA própria no app-env
    if [ -n "$(kubectl -n "$NS" get secret app-env -o jsonpath='{.data.CLAUDE_CODE_OAUTH_TOKEN}' 2>/dev/null)" ]; then
      apps="backend agent web"
    fi
    for app in $apps; do kubectl -n "$NS" scale "deployment/$app" --replicas=1; done
    for app in $apps; do kubectl -n "$NS" rollout status "deployment/$app" --timeout=6m; done
    echo "homologacao no ar com $tag ($apps)"
    ;;
  desligar)
    [ $# -eq 1 ] || uso
    desligar
    echo "homologacao desligada"
    ;;
  *) uso ;;
esac
