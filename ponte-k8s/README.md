# Ponte do Geomis (módulo DevOps, fase 3 — leitura e escrita com aprovação)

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
- Atende pedidos de leitura do Geomis: `get` de nós, pods, Deployments, StatefulSets, DaemonSets, Jobs, CronJobs, ConfigMaps,
  Secrets, Services, Ingresses, PVCs, PVs, StorageClasses, eventos e namespaces, e `logs` de pod.
- Observa o cluster (watch) e empurra um resumo quando algo muda.
- **Somente leitura por padrão** (`READ_ONLY=true`): o cliente do cluster só tem `GET`; leituras só aceitam `get`, `list` e
  `watch`; qualquer pedido de escrita é recusado e registrado. Para escrever, veja "Ligar a escrita".
- Lista fixa de tipos, liberada por cluster no Geomis. Namespaces de sistema (`kube-system`, `kube-public`, `kube-node-lease`)
  ficam fora, a menos que o dono os inclua no cadastro do cluster.
- **Secrets** (desligados por padrão): a lista e o detalhe saem só com nomes de chave e tamanho em bytes (`•••• (18 B)`), nunca
  valores, e só nos namespaces liberados para Secrets. Sem `watch` em Secrets (o fluxo de eventos traria os valores): só releitura
  a cada 60 s. **Revelar** o valor de UMA chave só acontece se o dono ligou "Permitir revelar valores" e o admin confirmou a senha
  no Geomis; o valor vai direto para a resposta e nunca para o arquivo de auditoria (só "quem leu qual chave"). Use o `Role`
  por namespace do final de `k8s/service-account-readonly.yaml` (nunca um ClusterRole com Secrets).
- A cada 10 min a Ponte confere (só com `GET`) se a service account lê Secrets além do liberado e avisa o Geomis, que mostra o
  aviso na tela do cluster.
- **Janela de conexão** (opcional): `WINDOW_START`, `WINDOW_END` e `TZ` no `.env`. Fora dela a Ponte termina o que estava em
  andamento, se desconecta, para de consultar o cluster e descarta a memória; volta sozinha quando a janela abre. Sem exceção e
  sem "ligar agora". O Geomis também recusa a Ponte fora da janela (é ele quem manda): para mudar a janela, altere no painel
  (pede senha) **e** aqui; na dúvida vale o mais restritivo. Os dias da semana são só do Geomis.
- Limites: 150 leituras/min, 1,5 MB por recurso, 256 KB e até 1000 linhas por log, 15 s por leitura.
- Máscara de segredos nos logs (Authorization, Bearer, token, password, secret, api key, chaves privadas, senha em URL) e nos
  valores de variáveis de ambiente dos recursos (por nome sensível ou por valor que parece segredo). ConfigMaps mostram valores com a mesma máscara.
- Auditoria local em `./logs/auditoria.log` (uma linha JSON por evento; nunca grava token, valor de Secret nem conteúdo de log).

## Ligar a escrita (opcional)

Comece por um namespace de teste.

1. No cluster: `kubectl apply -f k8s/role-escrita.yaml` (troque `teste` pelo namespace; um par Role/RoleBinding por
   namespace). O manifesto de leitura não muda. Secrets têm um bloco separado, comentado.
2. No `.env` da Ponte: `READ_ONLY=false`, e `docker compose up -d`.
3. No Geomis: **DevOps › Ponte e token**: ligue "Permitir escrita neste cluster", informe os namespaces de escrita, as ações,
   o máximo de réplicas e o limite por hora (pede a senha).

O que a Ponte aceita escrever (lista fixa): reiniciar rollout, escalar, rollback, pausar/retomar, imagem, env e resources de
Deployment, chaves existentes de ConfigMap e de Secret. Não há delete, apply de YAML, cordon, drain, exec nem port-forward.

Para cada pedido ela monta um **JSON Patch** (nunca um apply), confere que só o pedido muda, faz **dry-run no servidor** e
devolve o diff com um hash (HMAC com o token). Ao aplicar, remonta, exige o mesmo hash e o mesmo `resourceVersion`, aplica,
acompanha o rollout e informa "concluído" ou "falhou" (sem rollback automático). Valores de Secret nunca vão para o diff nem
para a auditoria. Trocar o token invalida as propostas pendentes. Para voltar a somente leitura: `READ_ONLY=true`.

## Desenvolvimento

```bash
npm install
npm test            # testes (node:test via tsx)
npx tsc --noEmit    # tipos
```
