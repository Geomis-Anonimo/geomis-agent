# DevOps — regras do módulo (leitura e escrita com aprovação)

Módulo **DevOps**: acompanhar clusters Kubernetes (k3s) de forma parecida com o Lens. Resumo e ponteiro em `REGRAS.md`, seção 24.
Código: `backend/src/main/java/com/geomis/k8s/**`, `web/views/devops.tsx`, `web/app/api/ponte/**`, `ponte-k8s/**`, migrações `V30__devops_clusters.sql`, `V31__devops_fase2.sql` e `V32__devops_fase3.sql`.

## 1. Como funciona

```
navegador ──► painel (BFF) ──► backend ◄── painel (BFF) ◄── Ponte ──► API do cluster (rede interna)
                                  │                          (conexão de SAÍDA, HTTPS)
                                  └─ fila de pedidos de leitura + fotos resumidas (memória)
```

- O Geomis **não conhece o endereço do cluster** e nunca o chama. Pedidos de leitura (detalhe de recurso, logs) ficam numa fila; a Ponte busca por long polling (`POST /ponte/poll`), lê o cluster e responde (`POST /ponte/resposta`).
- A Ponte observa o cluster (watch) e empurra um resumo por tipo (`POST /ponte/foto`) quando algo muda. As listas e a visão geral saem dessas fotos (sem perguntar ao cluster a cada clique).
- Sem Ponte conectada (nada visto há 45 s): leitura recusada na hora (503) e as fotos são descartadas ("sem dados ao vivo").

## 2. Quem vê o quê

| O quê | Quem |
|---|---|
| Tela DevOps, `/api/devops/**`, ferramentas `k8s_*` | Só admin |
| Cluster, token, auditoria | Só o dono que cadastrou (`owner` em toda consulta; outro dono recebe 404) |
| `/ponte/*` | Só quem tem o token do cluster (hash no banco) |

## 3. Token da Ponte

- `geo_pt_` + 64 hexadecimais (256 bits). Aparece **uma vez** (resposta de criar ou regenerar). No banco: SHA-256 e os 4 últimos caracteres.
- **Revogar**: `token_hash` vai a nulo, o cluster fica "revogado" e a Ponte é derrubada. **Regenerar**: troca o hash (o antigo morre) e reativa. Cada cluster é independente.
- Recusas (token ausente, formato errado, desconhecido, revogado, IP fora da lista): sempre `401 Não autorizado`, sem dizer o motivo. 20 falhas por minuto por IP bloqueiam por 429.
- Restrição opcional por IP de origem (o IP vem do `X-Client-IP` que o BFF repassa a partir do Cloudflare).

## 4. Política de leitura

- Tipos: `nodes`, `pods`, `deployments`, `events`, `namespaces`, `statefulsets`, `daemonsets`, `jobs`, `cronjobs`, `configmaps`, `secrets`, `services`, `ingresses`, `pvcs`, `pvs`, `storageclasses` (+ `pods/log`). Cada cluster liga/desliga tipos dentro dessa lista. Cluster novo liga todos **menos `secrets`** (ver seção 9); cluster da fase 1 mantém os tipos que já tinha.
- Namespaces: vazio = todos menos `kube-system`, `kube-public`, `kube-node-lease`; lista explícita = só os listados (incluir `kube-system` é decisão do dono).
- Verbos de leitura: `get`, `list`, `watch`. Com `READ_ONLY=true` o cliente do cluster na Ponte só implementa `GET`; o hub do backend recusa outro verbo antes de enfileirar (a exceção é `preparar`/`aplicar` do tipo `escrita`, seção 12).
- Valida nomes no padrão do Kubernetes (sem `/`, `..`, maiúsculas).

## 5. Máscara de segredos

Logs de pod passam pela máscara na Ponte e de novo no backend: `Authorization`, `Bearer`, campos `token`/`password`/`secret`/`api key`/`credential`, chaves privadas PEM, senha em URL (`://user:senha@`), e chaves conhecidas (GitHub, OpenAI, AWS, Slack, JWT). No YAML de recursos: `value` de variáveis de ambiente com nome sensível **ou com valor que parece segredo** (URL com senha, token conhecido, chave privada), campos de nome sensível, `connection string`, `managedFields` e `last-applied-configuration` somem. A tela mostra "máscara de segredos ligada". Não é garantia contra todo segredo.

## 6. Telas

- **Clusters**: cards (nome, ambiente, estado da Ponte, nós, pods, alertas) e "Cadastrar cluster"; atualiza a cada 5 s.
- **Cadastrar / ligar a Ponte**: formulário, token (uma vez), passo a passo, "Aguardando a Ponte conectar…" (atualiza a cada 3 s), cluster padrão do chat, gerar token novo, revogar, remover, auditoria do cluster.
- **Propostas, Histórico e proposta**: seção 12.
- **Dentro do cluster** (desktop): barra de clusters, menu (Visão geral e Nós; Cargas de trabalho: Pods, Deployments, StatefulSets, DaemonSets, Jobs, CronJobs; Configuração: ConfigMaps, Secrets; Rede: Services, Ingresses; Armazenamento: PVCs, PVs, StorageClasses; Cluster: Eventos, Namespaces; tipo não liberado fica desabilitado), lista com busca e filtros de namespace e estado, painel de detalhe (Resumo com ligações com clique, YAML somente leitura, Eventos, Logs com 100–1000 linhas e "Acompanhar" a cada 3 s; Secrets: Chaves, YAML, Eventos e Usado por).
- **Celular**: seleção de cluster, visão geral e alertas (com o estado "fora da janela"). As listas completas ficam só no desktop.
- Sem HTML cru (tudo é texto do React) e tema claro/escuro pelos tokens do Geomis.

## 7. Chat

`k8s_listar_clusters`, `k8s_listar_pods`, `k8s_ver_pod`, `k8s_logs_pod`, `k8s_listar_deployments`, `k8s_listar_nos`, `k8s_eventos`, `k8s_listar_statefulsets`, `k8s_listar_daemonsets`, `k8s_listar_jobs`, `k8s_listar_cronjobs`, `k8s_listar_configmaps`, `k8s_listar_secrets` (só nomes, tipos, chaves e tamanhos), `k8s_listar_services`, `k8s_listar_ingresses`, `k8s_listar_pvcs`. **Não existe ferramenta de revelar valor** (nem pelo WhatsApp). Fora da janela as ferramentas respondem "fora da janela, volta às HH:MM". Argumento `cluster` (nome). Um cluster só: usa. Vários: usa o padrão configurado; sem padrão devolve "Em qual cluster?" com as opções. Só admin, só leitura, auditado como origem `chat`. Respostas avisam que o conteúdo é dado do cluster.

## 8. Fase 2: novos recursos, ligações e alertas

Lista e detalhe de StatefulSets, DaemonSets, Jobs, CronJobs, ConfigMaps (valores com máscara de segredos), Secrets, Services, Ingresses, PVCs, PVs e StorageClasses. Ligações com clique, calculadas das fotos: Service → pods (selector), Ingress → Services, PVC → pods, pod → dono e PVCs, Secret/ConfigMap → "Usado por". Alertas novos na visão geral: Job falhado, CronJob suspenso, PVC pendente, StatefulSet/DaemonSet incompleto, Ingress sem backend.

## 9. Secrets: listar e revelar

- **Desligado por padrão.** Dois botões separados no cadastro: "Listar Secrets" (por namespace) e "Permitir revelar valores de Secrets". Mudar qualquer um deles (ou a janela) pede a senha do Geomis.
- **Listar**: nome, namespace, tipo, número de chaves, idade e, no detalhe, nome e tamanho em bytes de cada chave. Valor nunca na lista; no YAML `data`/`stringData` viram `•••• (N B)`. Sem `watch` de Secrets na Ponte (só releitura a cada 60 s). O backend aceita da Ponte só os campos de resumo.
- **Revelar** uma chave: só admin, janela aberta, revelação ligada, namespace liberado, **10 por minuto** (toda tentativa conta), **senha do Geomis** (reautenticação) e só então a Ponte lê aquela chave. O valor vive só na memória da requisição e na tela (30 s, "Copiar", some se a aba esconder); resposta `Cache-Control: no-store`; nunca em log, banco, histórico, cache ou arquivo. Auditoria do fato (quem, quando, cluster, namespace, Secret, chave), nunca do valor.
- Envs de pod e Deployment: `secretKeyRef` mostra "vem do Secret X, chave Y" com "Mostrar valor"; `configMapKeyRef` mostra o valor; env direta que parece segredo é mascarada e pode ser revelada (mesmas travas).
- **A IA nunca vê valores.** Só existe listagem no chat; o resultado de uma ferramenta passa pelo modelo e um valor ali seria vazamento.
- A Ponte avisa na tela do cluster se a service account lê Secrets além do liberado. Use `Role` por namespace (exemplo em `ponte-k8s/k8s/service-account-readonly.yaml`).

## 10. Janela de conexão

Por cluster: liga/desliga, dias, início, fim e fuso (padrão `America/Sao_Paulo`); "sempre ligado" é o padrão. Duas travas: o **Geomis manda** (fora da janela responde `423` à Ponte e recusa telas e chat: "fora da janela, volta às HH:MM") e a **Ponte** tem a defesa extra (`WINDOW_START`, `WINDOW_END`, `TZ` no `.env`): fora dela termina o que estava em andamento, se desconecta, para de consultar o cluster e descarta a memória. Sem exceção e sem "ligar agora"; para mudar, altere no painel (pede senha) e no `.env`; vale o mais restritivo. A tela mostra "Fora da janela · volta às HH:MM" em cinza, sem erro e sem contar como offline, com o último retrato (hora e contagens). Sem alertas fora da janela. Abertura e fechamento vão para a auditoria (agendador a cada 30 s).

## 11. Limitações conhecidas

- Transporte é long polling; WebSocket não foi feito (o BFF do Next não repassa WebSocket; precisaria de rota própria no ingress, dependência no backend e liberação de rede).
- Estado em memória: um único backend. Ao reiniciar o backend a Ponte reconecta sozinha (até ~25 s) e reenvia as fotos.
- "Streaming" de logs é repetir a leitura a cada 3 s (não há stream contínuo).
- Atualização ao vivo da tela é por consulta leve a cada 3 s (versão), não por push ao navegador.
- Fase 2: a janela é checada pelo agendador a cada 30 s e a Ponte a cada 15 s; o relógio da Ponte vale para o `.env` e o do backend para o cadastro (se divergirem, vale o mais restritivo). A abertura/fechamento na auditoria tem até 30 s de atraso. O retrato fora da janela fica só em memória (some se o backend reiniciar fora da janela). "Usado por" só vê o que as fotos mostram (tipos liberados no cluster, até 5000 itens por tipo). Segredos referenciados só em `envFrom`/volumes aparecem no "Usado por", mas a revelação é por chave.
- Eventos: os 300 mais recentes; listas do painel: 2000 linhas (Ponte pagina a leitura; até 5000 itens por tipo).
- Kubeconfig por comando (exec/auth-provider) e TLS sem verificação não são aceitos.
- Teste ponta a ponta com um cluster real é do dono, na homologação.

## 12. Fase 3: escrita com proposta, diff e aprovação

```
painel/chat ─► EscritaService ─► (fila) ─► Ponte: preparar  = JSON Patch + conferência de caminhos + dry-run + diff + hash
                    │  aprovação (uso único, 5 min)
                    └─────────────► (fila) ─► Ponte: aplicar   = remonta, confere resourceVersion e hash, PATCH, acompanha o rollout
```

| Ação | Botão liga/desliga | O que o patch pode mudar |
|---|---|---|
| reiniciar | reiniciar | anotação `kubectl.kubernetes.io/restartedAt` do pod template |
| escalar | escalar | `spec.replicas` (0 a máximo; 0 pede confirmação) |
| rollback | rollback | `spec.template` (volta ao ReplicaSet da revisão anterior ou escolhida) |
| pausar/retomar | pausar | `spec.paused` |
| imagem | deployment | `image` do container escolhido |
| env | deployment | as variáveis pedidas (criar, alterar, remover; `valueFrom` não) |
| resources | deployment | `requests`/`limits` de `cpu` e `memory` pedidos |
| configmap | configmap | chaves existentes pedidas |
| secret | secret (desligado) | chaves existentes pedidas; só painel com senha |

- **Cadastro** (mudar pede senha): permitir escrita (desligada), namespaces de escrita (dentro dos de leitura; sistema e `geomis-ponte` nunca; Secrets também exigem "Listar Secrets" no namespace), ações, máximo de réplicas (10), escritas por hora (20). Contam no limite as aplicações enviadas na última hora (inclusive as que falharam).
- **Rotas** (só admin, tudo por dono): `POST /api/devops/clusters/{id}/propostas`, `GET /api/devops/propostas[?historico=true]`, `GET /api/devops/propostas/{id}`, `POST .../{id}/aprovar|recusar|desfazer`. Não há rota de excluir nem de YAML.
- **Status**: pendente, aplicando, aplicada, recusada, expirada (prazo, janela, cluster removido, backend reiniciado), conflito, falhou. Rollout: acompanhando, concluído, falhou, não se aplica, sem resposta (12 min). A Ponte acompanha o rollout por até 10 min.
- **Protocolo**: pedidos `verbo` `preparar`/`aplicar`, `tipo` `escrita` na mesma fila da leitura; o rollout volta por `POST /ponte/resposta` com `id: "rollout"`. Nenhuma rota de entrada nova.
- **Segredos**: env e ConfigMap sensíveis aparecem mascarados no diff ("valor atual/novo, oculto"); o texto mascarado não é aceito como valor novo; valor sensível não tem desfazer. Diff de Secret só com chaves e tamanhos, conferido de novo no backend.
- **RBAC**: `ponte-k8s/k8s/role-escrita.yaml` (opcional, por namespace; Secrets em bloco separado). O manifesto de leitura não muda.
- **Limitações**: qualquer mudança no objeto (até só de status) troca o resourceVersion e invalida a proposta (refazer); com o rollout em andamento isso é comum. ConfigMap/env/Secret: não cria nem remove chave (env pode criar e remover). Só containers principais (sem initContainers). Valor em várias linhas de Secret precisa marcar "várias linhas". Pedidos ficam na memória (um backend só; reiniciar expira as pendentes). Trocar o token da Ponte invalida as pendentes. Ponte antiga (sem a fase 3) recusa a escrita: atualize com `docker compose up -d --build`. Não há rollback automático.

