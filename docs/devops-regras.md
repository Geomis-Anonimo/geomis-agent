# DevOps — regras do módulo (fase 1, somente leitura)

Módulo **DevOps**: acompanhar clusters Kubernetes (k3s) de forma parecida com o Lens. Resumo e ponteiro em `REGRAS.md`, seção 24.
Código: `backend/src/main/java/com/geomis/k8s/**`, `web/views/devops.tsx`, `web/app/api/ponte/**`, `ponte-k8s/**`, migração `V30__devops_clusters.sql`.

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

- Tipos: `nodes`, `pods`, `deployments`, `events`, `namespaces` (+ `pods/log`). Cada cluster liga/desliga tipos dentro dessa lista; **não há como pôr Secrets**.
- Namespaces: vazio = todos menos `kube-system`, `kube-public`, `kube-node-lease`; lista explícita = só os listados (incluir `kube-system` é decisão do dono).
- Verbos: `get`, `list`, `watch`. O cliente do cluster na Ponte só implementa `GET`; o hub do backend recusa outro verbo antes de enfileirar.
- Valida nomes no padrão do Kubernetes (sem `/`, `..`, maiúsculas).

## 5. Máscara de segredos

Logs de pod passam pela máscara na Ponte e de novo no backend: `Authorization`, `Bearer`, campos `token`/`password`/`secret`/`api key`/`credential`, chaves privadas PEM, senha em URL (`://user:senha@`), e chaves conhecidas (GitHub, OpenAI, AWS, Slack, JWT). No YAML de recursos: `value` de variáveis de ambiente com nome sensível, campos de nome sensível, `managedFields` e `last-applied-configuration` somem. A tela mostra "máscara de segredos ligada". Não é garantia contra todo segredo.

## 6. Telas

- **Clusters**: cards (nome, ambiente, estado da Ponte, nós, pods, alertas) e "Cadastrar cluster"; atualiza a cada 5 s.
- **Cadastrar / ligar a Ponte**: formulário, token (uma vez), passo a passo, "Aguardando a Ponte conectar…" (atualiza a cada 3 s), cluster padrão do chat, gerar token novo, revogar, remover, auditoria do cluster.
- **Dentro do cluster** (desktop): barra de clusters, menu (Visão geral, Nós, Pods, Deployments, Eventos, Namespaces; "Em breve" desabilitados: StatefulSets, Jobs e CronJobs, ConfigMaps e Secrets, Rede e armazenamento), lista com busca e filtros de namespace e estado, painel de detalhe (Resumo, YAML somente leitura, Eventos, Logs com 100–1000 linhas e "Acompanhar" a cada 3 s).
- **Celular**: seleção de cluster, visão geral e alertas. As listas completas ficam só no desktop.
- Sem HTML cru (tudo é texto do React) e tema claro/escuro pelos tokens do Geomis.

## 7. Chat

`k8s_listar_clusters`, `k8s_listar_pods`, `k8s_ver_pod`, `k8s_logs_pod`, `k8s_listar_deployments`, `k8s_listar_nos`, `k8s_eventos`. Argumento `cluster` (nome). Um cluster só: usa. Vários: usa o padrão configurado; sem padrão devolve "Em qual cluster?" com as opções. Só admin, só leitura, auditado como origem `chat`. Respostas avisam que o conteúdo é dado do cluster.

## 8. Limitações conhecidas

- Transporte é long polling; WebSocket não foi feito (o BFF do Next não repassa WebSocket; precisaria de rota própria no ingress, dependência no backend e liberação de rede).
- Estado em memória: um único backend. Ao reiniciar o backend a Ponte reconecta sozinha (até ~25 s) e reenvia as fotos.
- "Streaming" de logs é repetir a leitura a cada 3 s (não há stream contínuo).
- Atualização ao vivo da tela é por consulta leve a cada 3 s (versão), não por push ao navegador.
- Eventos: os 300 mais recentes; listas do painel: 2000 linhas (Ponte pagina a leitura; até 5000 itens por tipo).
- Kubeconfig por comando (exec/auth-provider) e TLS sem verificação não são aceitos.
- Teste ponta a ponta com um cluster real é do dono, na homologação.
