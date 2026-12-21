# Ponte do Geomis (módulo DevOps, fase 1 — somente leitura)

A Ponte roda **dentro da rede do cluster** e abre uma conexão **de saída** para o Geomis. O Geomis nunca se conecta ao
cluster e nenhuma porta de entrada é aberta. Um cluster = uma Ponte = um token.

## Instalação

1. No Geomis: **DevOps › Cadastrar cluster**. Copie o token (aparece uma vez).
2. No cluster, crie a service account somente leitura: `kubectl apply -f k8s/service-account-readonly.yaml`.
   Monte um kubeconfig dela (servidor, CA e o token do Secret `geomis-ponte-token`) em `kubeconfig-readonly.yaml`.
   **Não use o kubeconfig de admin do k3s.**
3. No servidor que alcança o cluster:

```bash
git clone <repo> && cd geomis-agent/ponte-k8s
cp .env.example .env     # preencha GEOMIS_URL e GEOMIS_TOKEN
docker compose up -d --build
```

A tela do cluster no Geomis muda de "Aguardando a Ponte conectar…" para "Ponte conectada · ping N ms".

## O que ela faz

- Conexão de saída HTTPS (long polling) só para o domínio de `GEOMIS_URL`, com certificado verificado, sem seguir redirecionamentos.
  Reconecta sozinha (backoff de 1 s a 60 s com jitter) e detecta conexão morta (40 s sem resposta).
- Atende pedidos de leitura do Geomis: `get` de nó, pod, deployment, evento e namespace, e `logs` de pod.
- Observa o cluster (watch) e empurra um resumo quando algo muda.
- **Somente leitura:** só existe `GET` no código do cliente do cluster; verbos diferentes de `get`, `list` e `watch` são
  recusados e registrados. `READ_ONLY=true` é obrigatório (senão a Ponte nem inicia).
- Lista fixa de tipos (nodes, pods, deployments, events, namespaces). **Secrets não existem.** Namespaces de sistema
  (`kube-system`, `kube-public`, `kube-node-lease`) ficam fora, a menos que o dono os inclua no cadastro do cluster.
- Limites: 150 leituras/min, 1,5 MB por recurso, 256 KB e até 1000 linhas por log, 15 s por leitura.
- Máscara de segredos nos logs (Authorization, Bearer, token, password, secret, api key, chaves privadas, senha em URL) e nos
  valores de variáveis de ambiente dos recursos.
- Auditoria local em `./logs/auditoria.log` (uma linha JSON por evento; nunca grava token nem conteúdo de log).

## Desenvolvimento

```bash
npm install
npm test            # testes (node:test via tsx)
npx tsc --noEmit    # tipos
```
