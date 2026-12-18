# Métricas — regras do módulo

Módulo **Métricas** (observabilidade do Geomis): fluxo ao vivo, consumo de IA e anomalias. Resumo e ponteiro em `REGRAS.md`, seção 22.
Código: `backend/.../metricas/**`, `web/views/metricas.tsx`, `agent/src/providers/*` (uso de tokens).

## 1. O que é coletado

**Uso de IA (por chamada, por dono)** — um registro por chamada ao modelo, feito em `AgentClient.call` (ponto único: chat do painel,
WhatsApp, evoluções de código/documentação do agente; lembretes, monitoramento e documentos não chamam o modelo hoje, então não geram registro):

| Campo | Observação |
|---|---|
| dono | e-mail de quem falou com o agente |
| provedor | `anthropic`, `openai`, `gemini`, `deepseek`, `compat` (os mesmos nomes de Configurações → Chaves de IA; a conversa "claude" vira "anthropic") |
| modelo | id do modelo |
| origem | `chat` (painel), `whatsapp`, `evolucoes` |
| tokens de entrada e saída | informados pelo provedor; Claude: entrada = `input` + `cache_creation` (leitura de cache não conta) |
| latência (ms) | tempo da chamada ao agente, somando as rodadas de ferramenta |
| status | `ok`, `erro`, `429` (limite/cota), `timeout` |
| custo e tipo | `real` (informado pelo provedor), `estimado` (tabela de preços), `eq` (assinatura), `sem_preco` |
| data/hora | |

**Infraestrutura (só admin)** — a cada 30 s, 23 séries em 9 nós:

- servidor/API: CPU, memória (heap da API), disco usado (`/`), rede (KB/s, `/proc/net/dev`), requisições/min, latência p95, erros 5xx/min;
- proxy: requisições/min que chegaram com cabeçalho `X-Forwarded-*` (o proxy não é visto por dentro);
- IA: chamadas/min, erros/min, latência média;
- WhatsApp: mensagens do agente (5 min) e falhas de envio agendado (24 h);
- MCP: chamadas e erros de ferramentas (5 min), aprovações pendentes;
- banco: conexões, queries ativas há mais de 5 s, tamanho;
- lembretes: disparos (10 min), disparos com falha (24 h);
- evoluções de código: pedidos em andamento e que falharam.

## 2. Privacidade e isolamento

- Só contagens e metadados. **Nunca** texto de mensagem, prompt, resposta, chave ou segredo (nem o registro tem campo para isso).
- Os registros do Claude Code são lidos só pelos números (data, modelo, tokens); o texto das linhas é descartado.
- Nenhum dado sai do servidor: sem telemetria nem serviço externo.
- Consumo de IA: cada usuário vê só o próprio (o dono vem do login, nunca da requisição; a consulta sempre filtra por dono).
- Infraestrutura, anomalias, Claude Code, preços e parâmetros: só admin (cada endpoint confere `ROLE_ADMIN`; a tabela de preços é lida por todos no backend, mas só o admin a vê e edita na tela).

## 3. Fórmulas

**Custo estimado** = `tokens_in ÷ 1.000.000 × preço_entrada + tokens_out ÷ 1.000.000 × preço_saída` (US$ por milhão de tokens).
O modelo casa pelo prefixo cadastrado mais longo, sem diferenciar maiúsculas e ignorando o "provedor/" do OpenRouter.
Se o provedor devolveu o custo real, ele vale no lugar. Sem preço e sem custo real: custo desconhecido ("—"), nunca inventado.
Chamada do Claude com a configuração do servidor (`auth = owner`) é tratada como assinatura: custo marcado **eq.** (equivalente na API).
Como o backend não distingue assinatura de chave de API do servidor, o rótulo "eq." também aparece quando o servidor usa `ANTHROPIC_API_KEY`.

**Faixa normal** (por série, dia da semana e hora, em UTC): média e desvio populacional de todas as amostras do mesmo dia da semana
e hora nas últimas 4 semanas (calculado a partir dos agregados por hora: `n`, soma e soma dos quadrados). Desvio mínimo usado = máx(desvio, 5% da média, 0,01).

**Anomalia**: valor fora de `média ± k × desvio` (k = 3) **por pelo menos 3 minutos seguidos**. Com menos de 7 dias de histórico da série
(ou menos de 10 amostras no mesmo dia/hora), vale só o limite fixo da série (ex.: CPU > 90%) e a tela avisa que a faixa está sendo aprendida.
- Severidade (faixa): distância z < 1,5k → informação; < 2k → atenção; ≥ 2k → erro. Severidade (limite fixo): acima do limite → atenção; acima de 1,5× → erro.
- Comparação: `valor ÷ esperado` ("3,2× acima do normal"; abaixo: "0,4× do normal (abaixo)").
- Estado: **em aberto** → **observando** (voltou ao normal; espera 5 min) → **resolvida**. Voltar a sair da faixa enquanto observa reabre.
- Possível causa: quando uma série relacionada também está em aberto (ex.: latência p95 ↔ CPU, conexões e queries lentas do banco).
- Aviso: pelos canais do evento **Métricas** em Configurações → Notificações (padrão: só push), para cada admin. Intervalo mínimo entre avisos
  da mesma anomalia: 30 min. "Silenciar 1 h" suspende os avisos dela.
- "Criar tarefa": cria no primeiro squad ativo do board de Tarefas (A fazer; prioridade alta se for erro; tag `metricas`; link `/metricas`).

**Projeção do Claude Code** (estimativa): ritmo = tokens usados na janela ÷ tempo decorrido; esgota em `(limite − usados) ÷ ritmo`. Se isso cai antes do reset,
a tela avisa ("a sessão chega a 100% às HH:mm, antes do reset às HH:mm").
- Sessão de 5 h: começa na primeira mensagem depois de a anterior acabar; o reset é início + 5 h.
- Semana: desde o último reset semanal informado pelo dono (dia da semana e hora, fuso de São Paulo).
- Limites (sessão, semana, Opus) são informados pelo dono em Ajustes; sem eles, a tela mostra tokens e "—" no percentual.

## 4. Retenção (padrões, configuráveis em Ajustes)

| Dado | Retenção |
|---|---|
| bruto (chamadas de IA e amostras de infraestrutura) | 7 dias |
| agregado por minuto (infraestrutura) | 30 dias |
| agregado por hora (IA e infraestrutura) | 1 ano |

A limpeza roda de hora em hora. O uso de IA é agregado por hora (não por minuto): para minuto a minuto vale o bruto de 7 dias.
Os gráficos e tabelas de IA saem sempre do agregado por hora; a faixa normal sai do agregado por hora (1 ano ≥ 4 semanas).

## 5. Impacto mínimo

O registro de IA roda em outra thread, com fila curta (cheia = descarta), e qualquer falha só vai para o log: a chamada de IA segue normalmente.
O filtro de requisições só conta; nunca altera a resposta. A coleta de infraestrutura é independente por série: uma sonda que falha só deixa aquela série sem ponto.

## 6. Estados vazios

"Sem dados neste período"; "Sem chave" (provedor esmaecido, com atalho "Cadastrar chave"); "Sem uso no período"; "Faixa normal em aprendizado";
"Sem dados do Claude Code" com o motivo (pasta inexistente/sem permissão ou sem mensagens recentes); preço ausente = "—".

## 7. Tela

- Admin: abas Fluxo ao vivo, Consumo de IA, Anomalias e Ajustes. Demais usuários: só Consumo de IA.
- Fluxo: Cliente → Proxy/TLS → Geomis API → IA, WhatsApp, MCP e Banco (mais Lembretes e Evoluções em cartões). Atualiza a cada 5 s com a janela visível.
  Visual (referência aprovada): nós como blocos de ícone (Cliente e Proxy 72×72, API 104×104 com brilho), serviços em cartões 208×60 com ponto de saúde,
  fundo com grade de pontos, trilhas de circuito em SVG (base de 3 px, fio de acento tracejado, pontos de solda e "pacotes" em `animateMotion`);
  com `prefers-reduced-motion` ficam só o estado e os números. Estado do nó: saudável (cor de acento), lento (âmbar, anomalia de atenção/informação em aberto),
  erro (vermelho, anomalia de erro em aberto), sem dados (apagado). Nunca verde. Abaixo: 4 indicadores com sparkline, requisições por minuto e latência por etapa
  (só Geomis API e IA são medidas hoje; as demais mostram "—").
- Clicar num nó abre o detalhe na própria tela (indicadores do nó, gráfico contra a faixa normal com o pico marcado, anomalias e cobertura das 8 áreas monitoradas).
- Abas em controle segmentado (fundo elevado, aba ativa no tom do painel).
- Painel estreito (celular ou painel pequeno da Mesa): fluxo na vertical; banner de anomalias no topo; aba "Métricas" na barra inferior.
- Gráficos em SVG/CSS próprios, sem biblioteca.

## 8. Claude Code (como o servidor lê)

Lê `~/.claude/projects/**/*.jsonl` do usuário que roda a API, ou a pasta de `CLAUDE_CODE_LOGS_DIR`. Em contêiner, essa pasta normalmente não existe:
o cartão mostra "Sem dados" e explica. Para ver o uso, monte a pasta no contêiner e informe a variável.

## 9. Limitações

- Porcentagem do plano e reset do Claude Code são **estimativas** (sem API oficial); só o reset da sessão vem dos registros.
- Saldo, cota e limite dependem do que cada provedor expõe; hoje nenhum provedor é consultado (coluna "Limite / saldo" mostra "—"). Ex. a fazer: crédito do OpenRouter.
- A tabela de preços começa vazia: sem preço, o custo aparece como "—" até o admin cadastrar.
- Anomalias cobrem a infraestrutura (admin); não há detecção de anomalia do consumo de IA de cada usuário.
- Falhas de envio do WhatsApp e conexão da instância são medidas só pelo que está no banco (envios agendados com falha); não há sonda da conexão em si.
- Proxy/TLS é inferido pelos cabeçalhos `X-Forwarded-*` das requisições.
- Origem "lembretes" e "documentos" não existem para IA: esses módulos não chamam o modelo hoje.
- O teste de ponta a ponta na tela (animação, mobile, tema claro/escuro) é do dono, na homologação.
