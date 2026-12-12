# Deploy no Kubernetes (VPS)

Local você continua usando o `docker compose` da raiz. Aqui é a produção na VPS com Kubernetes (k3s).

```
deploy/
  k8s/base/              # workloads, NetworkPolicies, Ingress, backup (Kustomize)
  k8s/overlays/producao/ # domínio real, sem Ingress (Cloudflare Tunnel), Postgres compartilhado
  k8s/cert-manager/      # certificado curinga *.geomistechnologies.tech (DNS-01 Cloudflare)
  argocd/                # GitOps opcional: o cluster acompanha o repositório
```

## O que fica onde (e o que acontece se a VPS morrer)

| O quê | Onde | Se a VPS sumir |
|---|---|---|
| Código e manifests | GitHub (monorepo) | nada se perde |
| Imagens | GHCR (`ghcr.io/<você>/geomis-*`) | nada se perde |
| Sites | Postgres + branch `sites` do monorepo (ao "Salvar versão") | nada se perde |
| Banco (conversas, lembretes, docs, MCPs…) | Postgres na VPS | **backup diário** para fora (CronJob `geomis-backup`) |
| Segredos | Secret `app-env` | guarde o `.env` num cofre (ex.: Bitwarden) |
| Sessão do WhatsApp | Evolution | lê o QR Code de novo |

## Primeira vez

1. **DNS (uma vez só)**: na Cloudflare, `geomis-agent.geomistechnologies.tech` e `*.geomistechnologies.tech`
   apontando para o IP da VPS. Site novo não precisa de DNS novo.

2. **cert-manager** (certificado curinga):
   ```bash
   kubectl apply -f https://github.com/cert-manager/cert-manager/releases/latest/download/cert-manager.yaml
   # token da Cloudflare com permissão Zone:DNS:Edit SÓ nesta zona
   kubectl -n cert-manager create secret generic cloudflare-api-token --from-literal=api-token=<TOKEN>
   # troque o e-mail no arquivo antes
   kubectl apply -f deploy/k8s/cert-manager/wildcard.yaml
   ```

3. **Namespace e segredos** (nunca no Git):
   ```bash
   kubectl apply -f deploy/k8s/base/namespace.yaml
   kubectl -n geomis create secret generic app-env --from-env-file=.env
   # imagens privadas do GHCR: token clássico só com read:packages
   kubectl -n geomis create secret docker-registry ghcr \
     --docker-server=ghcr.io --docker-username=<seu-usuario> --docker-password=<TOKEN_READ_PACKAGES>
   ```
   O `.env` é o mesmo do compose (ver `.env.example`). Em produção use `COOKIE_SECURE=true`.

4. **Backup** (destino fora da VPS, via rclone). Exemplo com Backblaze B2:
   ```bash
   kubectl -n geomis create secret generic geomis-backup \
     --from-literal=BACKUP_PATH=geomis-backups/postgres \
     --from-literal=RCLONE_CONFIG_BACKUP_TYPE=b2 \
     --from-literal=RCLONE_CONFIG_BACKUP_ACCOUNT=<keyID> \
     --from-literal=RCLONE_CONFIG_BACKUP_KEY=<applicationKey>
   ```
   Para S3: `TYPE=s3`, `PROVIDER=AWS`, `ACCESS_KEY_ID`, `SECRET_ACCESS_KEY`, `REGION`.
   Recomendado: um remoto `crypt` do rclone por cima, para o arquivo sair criptografado.
   Restaurar: `pg_restore -h postgres -U $POSTGRES_USER -d geomis --clean arquivo.dump`.

5. **No overlay** `deploy/k8s/overlays/producao/kustomization.yaml`, troque `OWNER` pelo seu usuário do GitHub
   (só no `newName`; a pipeline faz isso sozinha depois) e confira o domínio.

6. **Aplicar** (na VPS atual, publicado pelo Cloudflare Tunnel e usando o Postgres compartilhado; ver o overlay):
   `kubectl apply -k deploy/k8s/overlays/producao`. Uma cópia renderizada fica em `~/k8s/geomis/geomis.yaml`
   na VPS, como a dos outros apps. O Argo CD (`deploy/argocd/`) continua opcional.

7. **Deploy automático** (mesmo padrão dos outros apps da VPS): uma chave SSH só deste repositório, presa por
   `command="/home/<usuário>/deploy-geomis.sh",restrict` no `~/.ssh/authorized_keys`. Segredos do repositório:
   `VPS_SSH_KEY` (chave privada), `VPS_KNOWN_HOSTS`, `VPS_USER` e `VPS_HOST`.

## Fluxo do dia a dia

1. Push na `main` → `ci.yml` testa (Maven, `npm audit`, build, Trivy).
2. `images.yml` gera as 3 imagens, **bloqueia se o Trivy achar HIGH/CRITICAL com correção** e publica no GHCR
   com as tags `sha-<7 caracteres do commit>` e `latest`.
3. O job `deploy` entra na VPS pela chave restrita e roda `deploy-geomis.sh <backend|agent|web> sha-xxxxxxx`
   (`kubectl set image` + `rollout status`), pelo [`scripts/deploy-vps.sh`](../scripts/deploy-vps.sh):
   - uma conexão SSH só, reaproveitada para os três apps, com até 6 tentativas e espera crescente
     (só repete erro de conexão, código 255; falha do rollout não é repetida);
   - se mesmo assim não conectar, o job `deploy-retry` tenta de outra máquina do GitHub (outro IP).
   - Quando falha de vez, o log mostra o IP do executor. Confira na VPS se ele foi bloqueado:
     `sudo fail2ban-client status sshd` (e o firewall do provedor).

Proteja a `main` no GitHub (Settings → Branches): exigir PR e checks verdes. O token que o Geomis usa para
versionar sites só consegue escrever na branch `sites`, nunca na `main`.

## Segurança no cluster

- `NetworkPolicy` padrão nega tudo; só existem os caminhos do compose (web→backend, backend→agente/Evolution/Postgres,
  agente→backend, Evolution→backend). O web não sai para a internet; o Postgres também não.
- Nenhum Ingress para backend, agente, Evolution ou Postgres. Só o `web` (painel + sites) é publicado.
- Pods sem root, sem escalada de privilégio, `capabilities: drop ALL`, `seccomp RuntimeDefault`,
  sistema de arquivos somente leitura no backend, agente e web. Token da service account não é montado.
- Namespace com Pod Security `baseline` (bloqueia pod privilegiado).
- Backend, agente e Evolution com uma réplica e `Recreate`: agendador de lembretes e sessão do WhatsApp
  não podem rodar duplicados.

## Migrar os dados da API antiga (lembretes e tarefas)

```bash
python3 scripts/importar-api-antiga.py caminho/para/app/api/data/api.db > importacao.sql
kubectl -n geomis exec -i postgres-0 -- sh -c 'psql -U "$POSTGRES_USER" -d geomis -v ON_ERROR_STOP=1' < importacao.sql
kubectl -n geomis rollout restart deploy/backend   # reagenda os lembretes importados
```
Os documentos (`docs/`) você importa pelo painel: Documentos → "+" → escolha a pasta.
