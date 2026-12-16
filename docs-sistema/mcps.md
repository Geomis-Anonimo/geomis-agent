## Estado atual
Tela de MCPs e integração Azure DevOps (ferramentas `azure_devops__*`). Criar/atualizar work item aceita `campos_extras` (objeto campo → valor) em `criar_work_item`, `atualizar_work_item` e em cada item de `criar_work_items_lote`. O campo pode ser o reference name (ex.: `Microsoft.VSTS.Scheduling.RemainingWork`, `Custom.Complexidade`) ou o nome amigável (ex.: "Remaining Work"), convertido pela API de campos do tipo (cache de 1 h por projeto + tipo). Antes de enviar e antes de gerar a aprovação, o Geomis valida: campo inexistente (com sugestão de parecidos), tipo do valor (número, texto, data, booleano) e valor fora da lista permitida (o erro lista os valores aceitos). Os campos entram no PATCH como operações `add` em `/fields/<referenceName>`. `campos_work_item(projeto, tipo)` lista reference name, nome amigável, obrigatório, tipo, valor padrão e valores permitidos. O pedido de aprovação mostra projeto, tipo, título e os extras (ex.: "Complexidade = Média"). Chamadas sem `campos_extras` funcionam como antes. `System.AreaId`/`System.IterationId` não são cobrados (o Azure os deriva do caminho); `area`/`iteracao` são conferidas na árvore do projeto e, se o caminho não existir, o erro lista os válidos. Sem área usa a raiz do projeto; sem iteração, a atual do time padrão, e o resultado traz `avisos`. Datas (`Due Date`) aceitam `AAAA-MM-DD` ou ISO completo (fuso America/Sao_Paulo). `criar_work_items_lote` valida todos os itens antes, pede uma única aprovação (com projeto, tipo e título de cada item) e devolve id e link por item. Ao subir uma versão nova, o catálogo de ferramentas do Azure DevOps de cada dono é atualizado sozinho (sem reconectar).

## Regras
- O PAT nunca vai para log nem para mensagem de erro; 429 respeita o Retry-After.
- Não existe ferramenta de exclusão de work item.

## Limitações conhecidas
- Regras do processo que dependem do estado só aparecem na validação do Azure DevOps (`validar_apenas`).

## Histórico
Azure DevOps: catálogo atualizado no deploy, AreaId/IterationId derivados do caminho, Due Date em America/Sao_Paulo, validação de área/iteração e avisos de padrões assumidos.
