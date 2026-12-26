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

É anomalia ficar 3 minutos fora da faixa normal (média ± 3 desvios do mesmo dia da semana e hora nas últimas 4 semanas, feriado como domingo, mínimo de 3 datas) ou acima do limite fixo. Por 3 minutos seguidos, também é crítico o WhatsApp principal desconectado, o banco sem responder ou metade ou mais das requisições com erro 5xx. A parada (queda a zero) de requisições, consultas ou mensagens recebidas vem desligada e pode ser ligada em Ajustes.

Gravidade crítico (estado em erro, parada ou limite fixo) avisa na hora; aviso, inclusive desvio estatístico forte, entra num resumo, no máximo um a cada 6 h. Fecha sozinha após 5 minutos normais. A cascata Banco → API → Cliente conta como um problema com a maior gravidade. O detalhe mostra valor atual, faixa esperada, direção, base usada, datas comparáveis, base fraca, feriado, gravidade e duração.

O contador separa críticos e avisos. Canais: evento "Métricas" em Configurações → Notificações.

Monitor externo: `/health` público no painel, só com status e versão (200 ou 503); como apontar um serviço de uptime está no README do repositório.

Claude Code (admin, estimativa): soma os tokens dos registros locais e mostra sessão de 5 h, semana e Opus, com o reset da sessão e o aviso de ritmo ("100% às 19:52, reset às 20:20"). Limites e reset semanal são informados pelo dono; sem acesso aos registros, o cartão diz "sem dados" e o motivo.

Limpeza do banco (admin, em Ajustes): job diário às 03:30 (America/Sao_Paulo, configurável) que apaga logs com mais de 90 dias, aprovações, auditoria e propostas do DevOps e conversas de evoluções encerradas com mais de 365 (estas com opção "nunca apagar"), tudo configurável por tabela, envios agendados só quando enviados ou cancelados, e métricas com mais de 180 dias. Nasce em simulação: mostra quantas linhas sairiam e só apaga depois que o admin liga. Há "Simular agora", as últimas execuções (contagens, duração e erro) e o inventário das tabelas com linhas e tamanho. Documentos e dados de negócio nunca são apagados; conversas só por idade se o admin ligar. Falha gera aviso pelo evento "Métricas".


## Histórico
Cartão de limpeza do banco com simulação e inventário; auditoria guardada por 365 dias e métricas por no máximo 180.

## Regras
Só contagens e metadados, nada sai do servidor. Consumo de IA isolado por dono (o total somado é só do admin); infraestrutura e limpeza só para o admin. Retenção: bruto 7 dias, por minuto 30 dias, por hora 180 dias (máximo). Se o registro falhar, a chamada de IA segue normalmente. Detalhes em docs/metricas-regras.md e REGRAS.md seções 22 e 25.

## Limitações conhecidas
A detecção roda dentro da API: com API ou banco fora do ar nada é avisado (use um monitor externo em /health). Só o WhatsApp principal é verificado, e desconectar de propósito também alarma; o aviso não chega pelo próprio WhatsApp. Com a parada ligada, pouco uso pode gerar alarme falso. Não há anomalia do consumo por usuário nem feriados locais. A cascata não prova causa e o proxy é inferido.

Claude Code é estimativa (sem registros em contêiner), saldo e cota não são consultados e os preços começam vazios.
Com a limpeza em simulação, agregados por hora e anomalias fechadas não são apagados. Backups antigos guardam os dados até a rotação. Envios agendados com falha não saem pelo job.

## Backlog / ideias
Apontar um serviço de uptime para /health
