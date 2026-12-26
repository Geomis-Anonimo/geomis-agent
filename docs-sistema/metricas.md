## Estado atual
Módulo **Métricas** (barra lateral, Mesa e aba "Métricas" na barra inferior do celular). Cada usuário vê o próprio consumo de IA; o admin vê também o fluxo ao vivo, as anomalias, o uso do Claude Code e os ajustes.

Consumo de IA: toda chamada ao modelo (chat do painel, WhatsApp e evoluções de código) registra dono, provedor, modelo, tokens de entrada e saída, origem, latência, status (ok, erro, 429, timeout) e custo, sem nunca guardar texto de mensagem, prompt, resposta ou chave.

A tela mostra tokens, custo estimado, provedores ativos e chamadas com erro, uma tabela por provedor (todos os de Configurações → Chaves de IA; sem chave aparece esmaecido com o atalho "Cadastrar chave"), tokens por hora empilhados por provedor e consumo por origem, com filtro por provedor e por período (hoje, 7 dias, 30 dias).

O custo vem da tabela de preços por modelo (editável em Ajustes, começa vazia; sem preço o custo é "—"), ou do custo real quando o provedor o informa; a assinatura do Claude mostra custo equivalente ("eq."). Saldo, cota e limite aparecem só quando o provedor expõe o dado; hoje mostram "—".

Fluxo ao vivo (admin): diagrama Cliente → Proxy/TLS → Geomis API → provedores de IA, WhatsApp, MCP e banco, com trilhas animadas (paradas com movimento reduzido) e estado por nó (saudável em cor de acento, lento em âmbar, erro em vermelho, sem dados apagado), atualizado a cada 5 s.

Os nós são blocos de ícone sobre um fundo de pontos, com trilhas de circuito e pacotes luminosos; abaixo ficam 4 indicadores com sparkline, requisições por minuto e latência por etapa (só API e IA são medidas hoje). Clicar num nó abre, na própria tela, os indicadores, o gráfico com a faixa normal e o pico marcado, as anomalias dele e a cobertura das 8 áreas monitoradas.

As abas são um controle segmentado. No celular o fluxo fica na vertical.

Média diária de IA: no Consumo de IA, média de 7 e de 30 dias completos por provedor, modelo e origem, hoje × média de 7 dias, projeção do mês, gráfico de barras por dia dos últimos 30 dias (tokens ou custo) com a média de 7 dias, filtros de provedor, modelo e origem e exportação CSV. Cada usuário vê só o próprio; o admin alterna entre "Meu consumo" e "Total" (soma de todos, sem dizer de quem é).

Anomalias (admin): a cada 30 s o sistema lê CPU, memória, disco, rede, requisições, latência p95, erros 5xx, IA, WhatsApp (inclusive mensagens recebidas), MCP, banco (inclusive consultas por minuto), lembretes e evoluções.

É anomalia ficar 3 minutos fora da faixa normal (média ± 3 desvios do mesmo dia da semana e hora nas últimas 4 semanas, feriado como domingo, mínimo de 3 datas) ou acima do limite fixo. Parada (queda a zero) de requisições, consultas ou mensagens recebidas alarma quando o volume esperado passa do mínimo; com base fraca, só 10 minutos zerados em horário comercial.

Gravidade crítico (parada, limite fixo, ou erro forte em Banco ou API) avisa na hora; aviso entra num resumo, no máximo um a cada 6 h. Fecha sozinha após 5 minutos normais. A cascata Banco → API → Cliente conta como um problema com a maior gravidade. O detalhe mostra valor atual, faixa esperada, direção, base usada, datas comparáveis, base fraca, feriado, gravidade e duração.

O contador separa críticos e avisos. Canais: evento "Métricas" em Configurações → Notificações.

Claude Code (admin, estimativa): soma os tokens dos registros locais e mostra sessão de 5 h, semana e Opus, com o reset da sessão e o aviso de ritmo ("100% às 19:52, reset às 20:20"). Limites e reset semanal são informados pelo dono; sem acesso aos registros, o cartão diz "sem dados" e o motivo.

## Histórico
Alarme de parada (queda a zero), gravidade crítico ou aviso com resumo, fechamento automático configurável, detalhe da anomalia, gráfico diário de IA com CSV e visão total do admin.

## Regras
Só contagens e metadados, nada sai do servidor. Consumo de IA isolado por dono (o total somado é só do admin); infraestrutura só para o admin. Retenção: bruto 7 dias, por minuto 30 dias, por hora 1 ano (configurável). Se o registro falhar, a chamada de IA segue normalmente. Detalhes e fórmulas em docs/metricas-regras.md e REGRAS.md seção 22.

## Limitações conhecidas
A detecção roda dentro da API: com API ou banco fora do ar nada é avisado (use monitor externo). Com base fraca, pouco uso pode gerar alarme de parada; consultas quase nunca zeram. Não há anomalia do consumo por usuário nem feriados locais. A cascata não prova causa e o proxy é inferido.

Claude Code é estimativa (sem registros em contêiner), saldo e cota não são consultados e os preços começam vazios.

## Backlog / ideias
Monitor externo para a API ou o banco fora do ar
