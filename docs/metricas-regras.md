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

**Infraestrutura (só admin)** — a cada 30 s, 28 séries em 9 nós:

- servidor/API: CPU, memória (heap da API), disco usado (`/`), rede (KB/s, `/proc/net/dev`), requisições/min, latência p95, erros 5xx/min;
- proxy: requisições/min que chegaram com cabeçalho `X-Forwarded-*` (o proxy não é visto por dentro);
- IA: chamadas/min, erros/min, latência média;
- WhatsApp: mensagens do agente (5 min), mensagens recebidas por minuto (contadas na chegada, sem as do próprio dono) e falhas de envio agendado (24 h);
- MCP: chamadas e erros de ferramentas (5 min), aprovações pendentes;
- banco: conexões, consultas por minuto (comandos que o app manda ao banco, sem olhar o SQL; a própria coleta fica de fora), queries ativas há mais de 5 s, tamanho;
- estado (1 = bem, 0 = em erro): conexão do WhatsApp principal, saúde da API e do banco;
- lembretes: disparos (10 min), disparos com falha (24 h);
- evoluções de código: pedidos em andamento e que falharam.

## 2. Privacidade e isolamento

- Só contagens e metadados. **Nunca** texto de mensagem, prompt, resposta, chave ou segredo (nem o registro tem campo para isso).
- Os registros do Claude Code são lidos só pelos números (data, modelo, tokens); o texto das linhas é descartado.
- Nenhum dado sai do servidor: sem telemetria nem serviço externo.
- Consumo de IA: cada usuário vê só o próprio (o dono vem do login, nunca da requisição; a consulta filtra por dono). Exceção: o admin pode pedir o **Total** (média diária e CSV), somado no banco sem o dono; sem conversa nem texto.
- Infraestrutura, anomalias, Claude Code, preços e parâmetros: só admin (cada endpoint confere `ROLE_ADMIN`; a tabela de preços é lida por todos no backend, mas só o admin a vê e edita na tela).

## 3. Fórmulas

**Custo estimado** = `tokens_in ÷ 1.000.000 × preço_entrada + tokens_out ÷ 1.000.000 × preço_saída` (US$ por milhão de tokens).
O modelo casa pelo prefixo cadastrado mais longo, sem diferenciar maiúsculas e ignorando o "provedor/" do OpenRouter.
Se o provedor devolveu o custo real, ele vale no lugar. Sem preço e sem custo real: custo desconhecido ("—"), nunca inventado.
Chamada do Claude com a configuração do servidor (`auth = owner`) é tratada como assinatura: custo marcado **eq.** (equivalente na API).
Como o backend não distingue assinatura de chave de API do servidor, o rótulo "eq." também aparece quando o servidor usa `ANTHROPIC_API_KEY`.

**Faixa normal** (por série): média e desvio populacional das leituras das datas **comparáveis** das últimas 4 semanas, calculados
dos agregados por hora (`n`, soma e soma dos quadrados).
- Comparável = mesmo dia da semana e mesma hora, no fuso do painel (`claude_zona`, padrão America/Sao_Paulo).
- **Feriado conta como domingo**: feriados nacionais, Carnaval (segunda e terça), Sexta-feira Santa e Corpus Christi (lista em `Feriados`). O feriado também sai da base do dia útil.
- A hora em andamento não entra (a anomalia não vira a própria referência).
- **Mínimo de amostras**: 7 dias de histórico **e** 3 datas comparáveis (`amostras_minimas`, nunca maior que `semanas`). As 120 leituras de uma hora contam como **uma** data. Sem isso, vale só o limite fixo.
- **Piso de desvio**: desvio usado = máx(desvio, piso da série, 5% da média, 0,01).

**Anomalia**: valor fora de `média ± k × desvio` (k = 3), na direção da série e acima do volume mínimo, **ou** acima do limite fixo (vale sempre,
mesmo que a faixa ache normal), **por pelo menos 3 minutos seguidos**.

| Série | Direção | Piso de desvio | Mínimo para alarmar |
|---|---|---|---|
| Requisições e proxy (req/min) | acima (requisições: e parada) | 10 | 60 |
| Latência p95 (ms) | acima | 200 | 800, e ao menos 10 req/min no ciclo (vale também para o limite fixo) |
| Erros 5xx/min | acima | 1 | 2 |
| CPU (%) | acima | 5 | 50 |
| Memória (%) | acima | 5 | 70 |
| Disco (%) | acima | 2 | 75 |
| Rede (KB/s) | acima | 50 | 500 |
| IA: chamadas/min · erros/min · latência (ms) | acima | 2 · 1 · 5000 | 10 · 2 · 20000 |
| WhatsApp: mensagens · falhas | acima | 3 · 1 | 10 · 2 |
| WhatsApp: recebidas/min | acima (e parada) | 3 | 10 |
| MCP: chamadas · erros · aprovações | acima | 5 · 2 · 2 | 20 · 3 · 3 |
| Banco: conexões · queries lentas | acima | 3 · 1 | 20 · 2 |
| Banco: consultas/min | acima (e parada) | 30 | 300 |
| Banco: tamanho (MB) | acima e abaixo | 50 | — |
| Lembretes: disparos · falhas | acima | 3 · 1 | 10 · 2 |
| Evoluções: em andamento · falhas | acima | 2 · 1 | 5 · 2 |

O volume mínimo vale para a faixa, não para o limite fixo (a exceção é a latência p95, que exige 10 req/min nos dois).

Limites fixos: p95 2000 ms; 5xx 5/min; CPU, memória e disco 90%; erros de IA 5/min; latência de IA 60 s; falhas de envio 3; erros de MCP 10;
aprovações pendentes 10; conexões 80; queries lentas 3; falhas de lembretes 2; falhas de evoluções 3.

**Parada (queda a zero)**, desligada por padrão — séries: requisições na API, consultas no banco e mensagens do WhatsApp recebidas.

| Situação | Dispara quando | Parâmetros (padrão) |
|---|---|---|
| Base forte (3+ datas comparáveis) | valor ≤ quase zero por 3 min **e** média do dia e hora > mínimo da série | `parada_minutos` 3, `parada_quase_zero` 0, `parada_min_requisicoes` / `_consultas` / `_whatsapp` **0 (desligada)** |
| Base fraca | valor ≤ quase zero por 10 min em horário comercial (seg–sex, sem feriado) **e** a série teve movimento nos últimos 7 dias | `parada_base_fraca_minutos` 10, `comercial_inicio` 8, `comercial_fim` 18 |

- Mínimo 0 (padrão) desliga a parada da série; para ligar, informe o volume esperado por minuto (ex.: 5) em Ajustes. A contagem usa leituras de 30 s × 2, ou seja, os valores vêm de 2 em 2 por minuto.
- Feriado usa a base dos domingos e não é horário comercial; madrugada tem esperado baixo.
- Enquanto a parada está em aberto, continuar zerada a mantém aberta, mesmo em hora de pouco movimento. Com movimento de volta, segue o fechamento normal.
- Queda que não chega a zero continua sem alarme (só o tamanho do banco alarma na queda).

**Estado** — sondas diretas; `0` seguido por `estado_minutos` (3) abre um **crítico**, sem faixa normal. Voltar a `1` segue o fechamento normal.

| Série | Em erro quando | Observação |
|---|---|---|
| `whatsapp.conexao` | o número principal não está `open` na Evolution (inclui Evolution sem resposta em 5 s) | só abre se esteve conectado nos últimos 7 dias; sem Evolution configurada não há leitura |
| `db.saude` | `SELECT 1` falha ou passa de 5 s | pinta o nó Banco de "Erro" na hora |
| `api.saude` | metade ou mais das requisições do ciclo (30 s) com 5xx | sem requisições no ciclo conta como normal; pinta o nó da API |

**Gravidade** — **crítico**: estado em erro, parada ou limite fixo estourado.
**Aviso**: o resto (fora da faixa sem estourar limite fixo), inclusive desvio de 6 ou mais no Banco ou na API. A anomalia guarda a maior gravidade que teve.

**Cascata Banco → API → Cliente**: anomalia da API ou do Cliente que começou até 10 minutos antes ou depois de uma em nível mais fundo é marcada como
efeito dela (a origem é a mais funda; no empate, a mais antiga). O incidente leva a gravidade do item mais grave, conta como um problema e avisa uma vez
(outro item só avisa se for mais grave que os já avisados). Disco e tamanho do banco não entram.

- Comparação: `valor ÷ esperado` ("3,2× acima do normal"; abaixo: "0,4× do normal (abaixo)"; parada: "parado (sem movimento)").
- Estado: **em aberto** → **observando** (leitura normal) → **resolvida** após `fechamento_minutos` (5) seguidos. Sair da faixa enquanto observa reabre e
  recomeça a contagem (a parada reabre só se voltar a cumprir a regra). Início = primeira leitura fora; fim = primeira leitura de volta. Latência de IA sem chamadas conta como normal.
- Detalhe: métrica, valor atual, faixa esperada, direção, base usada, datas comparáveis, "base fraca", feriado, gravidade, início, fim e duração.
- Possível causa: quando uma série relacionada também está em aberto (ex.: latência p95 ↔ CPU, conexões e queries lentas do banco).
- Aviso crítico: na hora, pelos canais do evento **Métricas** em Configurações → Notificações (padrão: só push), para cada admin, com intervalo mínimo
  de 30 min por anomalia. "Silenciar 1 h" suspende.
- Resumo de avisos: quando o mais antigo pendente completa `resumo_avisos_horas` (6), sai uma mensagem com todos (até 10 listados). Nunca dois na mesma
  janela; 0 = só na tela.
- "Criar tarefa": cria no primeiro squad ativo do board de Tarefas (A fazer; prioridade alta se for crítico; tag `metricas`; link `/metricas`).

**Média diária de IA** (por usuário): dias completos antes de hoje, no fuso do painel; dias sem uso contam como zero; com menos de 7 ou 30 dias desde o primeiro uso (olhando até 60 dias atrás), divide só pelos dias existentes. Mostrada por provedor, modelo e origem, em tokens e custo.
- Gráfico: barras dos últimos 30 dias (tokens ou custo) e linha com a média dos 7 dias **anteriores** a cada dia. Filtros de provedor, modelo e origem valem para gráfico, tabela e CSV.
- CSV (30 dias): dia, provedor, modelo, origem, chamadas, tokens de entrada e saída, custo (US$) e erros; separador ";" e vírgula decimal. Célula que começaria como fórmula recebe apóstrofo.
- Hoje × média = tokens de hoje ÷ média de 7 dias.
- Projeção do mês = gasto do mês até ontem + máx(hoje, média 7 d) + média 7 d × dias que faltam. Sem dia completo de histórico: "—".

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
| agregado por hora (IA e infraestrutura) | 180 dias (mínimo 60, máximo 180) |
| anomalias fechadas e seus resumos; execuções da limpeza | 180 dias (máximo) |

Bruto e por minuto saem de hora em hora. O agregado por hora, as anomalias fechadas e as execuções saem pelo job diário de
limpeza do banco (REGRAS.md 25), que nasce em simulação: até o admin ligar a exclusão real, eles não são apagados. A base das
anomalias (4 semanas; com o máximo de 26 semanas, usa o que houver em 180 dias) e a média diária cabem no prazo. O uso de IA é agregado por hora (não por minuto): para minuto a minuto vale o bruto de 7 dias.
Os gráficos e tabelas de IA saem sempre do agregado por hora; a faixa normal sai do agregado por hora (180 dias ≥ 4 semanas).

A mesma limpeza cuida dos logs (REGRAS.md 25): chamadas de ferramentas e MCP saem em 90 dias; aprovações e auditoria do DevOps, em 365.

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
  com `prefers-reduced-motion` ficam só o estado e os números. Estado do nó: saudável (cor de acento), lento (âmbar, aviso em aberto),
  erro (vermelho, anomalia crítica em aberto), sem dados (apagado). Nunca verde. Abaixo: 4 indicadores com sparkline, requisições por minuto e latência por etapa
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
- A lista de feriados é nacional (sem estaduais e municipais). A cascata é por nó e horário: não prova causa.
- Direção, piso de desvio e volume mínimo por série são fixos no código.
- Anomalias cobrem a infraestrutura (admin); não há detecção de anomalia do consumo de IA de cada usuário.
- A conexão do WhatsApp é verificada só no número principal. Desconectar de propósito também gera o crítico (silencie ou ignore), e ele fica em aberto até reconectar. O aviso não chega pelo próprio WhatsApp desconectado.
- A verificação de estado do banco não registra uma queda total (não há onde gravar): ela pega lentidão e falhas parciais; a queda total é do monitor externo.
- Proxy/TLS é inferido pelos cabeçalhos `X-Forwarded-*` das requisições.
- Origem "lembretes" e "documentos" não existem para IA: esses módulos não chamam o modelo hoje.
- O teste de ponta a ponta na tela (animação, mobile, tema claro/escuro) é do dono, na homologação.
- **A detecção roda dentro da API e guarda no mesmo banco.** API ou banco fora do ar não geram anomalia nem aviso; use um monitor externo apontado para `/health` (README, "Monitor externo").
- "Consultas por minuto" conta os comandos do app, incluindo as rotinas agendadas: na prática quase nunca chega a zero com o app no ar (por isso a parada vem desligada).
- Com a parada ligada e base fraca, um sistema de pouco uso pode ficar 10 min sem requisição ou mensagem em horário comercial e gerar crítico.
- Mensagens recebidas somam todas as contas.
- Série sem leitura (sonda falhando) mantém a anomalia aberta.
