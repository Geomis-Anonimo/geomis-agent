## Estado atual
Módulo **DevOps** (só admin; barra lateral, Mesa e grade do celular) para acompanhar clusters Kubernetes (k3s) de forma parecida com o Lens, **somente leitura** (fase 1). O Geomis nunca se conecta ao cluster: um app chamado **Ponte** (`ponte-k8s/`, instalado com `docker compose up -d --build`) roda dentro da rede do cluster e abre uma conexão de saída (HTTPS, long polling) para o Geomis. Nenhuma porta de entrada é aberta.

Cada cluster (um por dono) tem nome, ambiente (prod, hml, dev, outro), descrição, namespaces permitidos (vazio = todos menos os de sistema como kube-system), tipos permitidos (Nós, Pods e logs, Deployments, Eventos, Namespaces; Secrets não existem na fase 1) e IPs de origem opcionais. Cada cluster tem o seu **token da Ponte**: aparece uma única vez, fica só como hash e pode ser revogado ou regenerado sem afetar os outros. A tela mostra o estado da Ponte: conectada (com ping), offline (com a última conexão) ou aguardando conexão ("Aguardando a Ponte conectar…" atualiza sozinho).

Telas: seleção de cluster (cards com estado da Ponte, nós, pods e alertas, mais "Cadastrar cluster"); cadastro com passo a passo da Ponte; dentro do cluster, layout Lens (barra de clusters, menu Visão geral, Nós, Pods, Deployments, Eventos, Namespaces, itens "Em breve" desabilitados, lista com busca e filtros de namespace e estado, painel de detalhe com Resumo, YAML somente leitura, Eventos e Logs). Visão geral: saúde dos nós, pods por estado, alertas (CrashLoop, OOMKilled, Pendente) e eventos recentes. No celular: seleção de cluster, visão geral e alertas. As listas atualizam sozinhas quando a Ponte empurra mudanças (consulta leve a cada 3 s).

Segurança: Ponte só lê (get, list, watch; `READ_ONLY=true` obrigatório) e só conecta no domínio do Geomis com TLS válido; tipo ou namespace fora da lista são recusados e registrados; limites de tamanho, tempo e taxa; máscara de segredos nos logs (e valores sensíveis do YAML) na Ponte e de novo no Geomis, com o aviso "máscara de segredos ligada" na tela; auditoria no Geomis (quem, quando, cluster, o quê) e em arquivo local na Ponte; não existe delete nem apply de YAML.

Chat: ferramentas `k8s_listar_clusters`, `k8s_listar_pods`, `k8s_ver_pod`, `k8s_logs_pod`, `k8s_listar_deployments`, `k8s_listar_nos` e `k8s_eventos` (só leitura, só admin). Com mais de um cluster e sem a pessoa dizer qual, o agente pergunta "em qual cluster?"; existe um cluster padrão configurável; nunca escolhe sozinho. Kubeconfig e tokens nunca passam pelo chat.

## Histórico
Logs de pod: seletor de container e "Execução anterior", container padrão automático em pods com vários containers, aba Logs abre direto ao selecionar um pod e listagem paginada (até 5000 pods, 2000 linhas na tela).
Fase 1 criada: cadastro de clusters com token da Ponte, Ponte somente leitura (ponte-k8s), telas estilo Lens e ferramentas k8s_* no chat.

## O que faz hoje
Cadastra clusters Kubernetes, gera o token da Ponte de cada um, mostra o estado da Ponte, lista nós, pods, deployments, eventos e namespaces ao vivo, mostra YAML, eventos e logs (com máscara de segredos; escolha de container e da execução anterior) de um recurso e responde pelo chat às perguntas sobre pods, logs, deployments e eventos.

## Regras
Só admin e só leitura. O Geomis nunca se conecta ao cluster (a Ponte conecta de saída). Token da Ponte: uma vez, só hash, revogável por cluster. Lista fixa de tipos; Secrets não existem; namespaces de sistema fora por padrão; só get, list e watch. Limites de tamanho, tempo e taxa. Máscara de segredos nos logs. Auditoria no Geomis e na Ponte. Chat sempre pergunta o cluster quando há mais de um e não há padrão. Detalhes em docs/devops-regras.md e REGRAS.md seção 24.

## Limitações conhecidas
Transporte por long polling (WebSocket não implementado: o BFF do painel não repassa WebSocket). Fotos e estado da Ponte ficam em memória (um backend só). "Streaming" de logs é releitura a cada 3 s. Tela ao vivo por consulta leve a cada 3 s. Eventos: 300 mais recentes. Kubeconfig por comando e TLS sem verificação não são aceitos. Teste com cluster real é do dono, na homologação.

## Backlog / ideias
WebSocket (wss) como transporte principal, com long polling de reserva
Fase 2 (somente leitura): ConfigMaps, Secrets com valores sempre mascarados, Services, Ingresses, PVCs, StatefulSets, DaemonSets, Jobs e CronJobs
Fase 3 (escrita com aprovação do dono pelo painel ou /aprovar-acao): rollout restart, escalar réplicas, rollback, pausar e retomar rollout, editar Deployment (imagem, env, resources), editar ConfigMap e Secret
Fase 3: comparador de alterações (diff) antes de aprovar, patch conferido contra o pedido, dry-run no servidor e aprovação de uso único presa ao hash do diff, ao resourceVersion e ao cluster
Fase 3: exec e port-forward desligados por padrão, o dono liga na tela; permissões por cluster e READ_ONLY por Ponte
