## Estado atual
Módulo **Métricas** (barra lateral, Mesa e aba "Métricas" na barra inferior do celular). Cada usuário vê o próprio consumo de IA; o admin vê também o fluxo ao vivo, as anomalias, o uso do Claude Code e os ajustes.

Consumo de IA: toda chamada ao modelo (chat do painel, WhatsApp e evoluções de código) registra dono, provedor, modelo, tokens de entrada e saída, origem, latência, status (ok, erro, 429, timeout) e custo, sem nunca guardar texto de mensagem, prompt, resposta ou chave. A tela mostra tokens, custo estimado, provedores ativos e chamadas com erro, uma tabela por provedor (todos os de Configurações → Chaves de IA; sem chave aparece esmaecido com o atalho "Cadastrar chave"), tokens por hora empilhados por provedor e consumo por origem, com filtro por provedor e por período (hoje, 7 dias, 30 dias). O custo vem da tabela de preços por modelo (editável em Ajustes, começa vazia; sem preço o custo é "—"), ou do custo real quando o provedor o informa; a assinatura do Claude mostra custo equivalente ("eq."). Saldo, cota e limite aparecem só quando o provedor expõe o dado; hoje mostram "—".

Fluxo ao vivo (admin): diagrama Cliente → Proxy/TLS → Geomis API → provedores de IA, WhatsApp, MCP e banco, com trilhas animadas (paradas com movimento reduzido) e estado por nó (saudável em cor de acento, lento em âmbar, erro em vermelho, sem dados apagado), atualizado a cada 5 s. Os nós são blocos de ícone sobre um fundo de pontos, com trilhas de circuito e pacotes luminosos; abaixo ficam 4 indicadores com sparkline, requisições por minuto e latência por etapa (só API e IA são medidas hoje). Clicar num nó abre, na própria tela, os indicadores, o gráfico com a faixa normal e o pico marcado, as anomalias dele e a cobertura das 8 áreas monitoradas. As abas são um controle segmentado. No celular o fluxo fica na vertical.

Anomalias (admin): a cada 30 s o sistema lê CPU, memória, disco, rede, requisições, latência p95, erros 5xx, IA, WhatsApp, MCP, banco, lembretes e evoluções. A faixa normal é a média ± 3 desvios do mesmo dia da semana e hora nas últimas 4 semanas; fora dela por 3 minutos seguidos é anomalia. Com menos de 7 dias de histórico valem só limites fixos e a tela avisa. Cada anomalia mostra valor, comparação ("3,2× acima"), possível causa, severidade e estado (em aberto, observando, resolvida), com "Silenciar 1 h" e "Criar tarefa". O aviso sai pelos canais do novo evento "Métricas" em Configurações → Notificações (padrão só push), sem repetir em menos de 30 minutos.

Claude Code (admin, estimativa): soma os tokens dos registros locais e mostra sessão de 5 h, semana e Opus, com o reset da sessão e o aviso de ritmo ("100% às 19:52, reset às 20:20"). Limites e reset semanal são informados pelo dono; sem acesso aos registros, o cartão diz "sem dados" e o motivo.

## Histórico
Visual refeito conforme a referência aprovada (blocos de ícone, trilhas de circuito, abas segmentadas, detalhe do nó na própria tela), sem mudar dados nem regras. Corrigida a rota do detalhe do nó "ia" (Provedores de IA), que o BFF recusava com "Rota não permitida".

## Regras
Só contagens e metadados, nada sai do servidor. Consumo de IA isolado por dono; infraestrutura só para o admin. Retenção: bruto 7 dias, por minuto 30 dias, por hora 1 ano (configurável). Se o registro falhar, a chamada de IA segue normalmente. Detalhes e fórmulas em docs/metricas-regras.md e REGRAS.md seção 22.

## Limitações conhecidas
Porcentagem do plano e reset do Claude Code são estimativas. Saldo e cota dependem do que cada provedor expõe (hoje nenhum é consultado). A tabela de preços começa vazia. Anomalias cobrem só a infraestrutura (não o consumo de IA por usuário). O Proxy/TLS é inferido pelos cabeçalhos das requisições. Em contêiner, o servidor normalmente não enxerga os registros do Claude Code. O teste de ponta a ponta na tela é do dono, na homologação.

## Backlog / ideias
Consultar o crédito do OpenRouter e outros saldos quando o provedor expuser
Anomalia do consumo de IA por usuário
Sonda da conexão do WhatsApp
