## Estado atual
Skills internas (`geomis__*`) e servidores MCP externos, todos pelo mesmo caminho de permissão (Liberada, Perguntar antes, Bloqueada), registro e aprovação. MCPs comuns entram por HTTPS com Bearer, cabeçalhos próprios ou OAuth 2.0.

Azure DevOps (integração própria): na tela de MCPs, "Azure DevOps (URL da organização + PAT)". Informe `https://dev.azure.com/<org>`, o PAT e, se quiser, um projeto padrão. O PAT fica criptografado e nunca é exibido nem enviado ao modelo. O Geomis fala direto com a API REST (não usa o MCP da Microsoft). Ferramentas com prefixo `azure_devops__`: Boards (listar_projetos, listar_work_items, ver_work_item, criar_work_item, atualizar_work_item, comentar_work_item, listar_iteracoes), Repos somente leitura (listar_repositorios, listar_branches, listar_commits, listar_pull_requests, ver_pull_request) e Pipelines somente leitura (listar_pipelines, listar_execucoes, ultimo_build, resumo_ultimos_builds, ver_build). Leitura é liberada; criar, atualizar e comentar work item pedem aprovação do dono (ajustável). Não existe exclusão, disparo de pipeline, push, merge nem aprovação de PR. Cada dono tem a própria conexão.

## O que faz hoje
- Cadastro de MCP com teste de conexão; no Azure DevOps o botão "Testar conexão" lista os projetos.
- `resumo_ultimos_builds` monta a tabela do último build de cada pipeline de todos os projetos do PAT (hash curto e completo, resultado, data, link), com no máximo 5 chamadas simultâneas.
- Respostas do Azure DevOps trazem link do item, PR, commit ou build; limite padrão de 50 resultados com `pular` para carregar mais.

## Regras
- Azure DevOps: só `dev.azure.com`; 401/403 explicam qual escopo do PAT falta (Work Items Read & Write, Code Read, Build Read, Project and Team Read); 429 respeita o Retry-After.
- O PAT nunca vai para log nem para mensagem de erro.

## Limitações conhecidas
- Azure DevOps Server (instalado na empresa), Releases clássicos, logs completos de build e download de artefatos não existem.
- Não há WIQL livre; `pular` vai até 1000; o filtro de autor em pull requests é aplicado depois de buscar a página.

## Histórico
Integração com o Azure DevOps (boards, repos e pipelines) via API REST e PAT, exibida como servidor na tela de MCPs.
