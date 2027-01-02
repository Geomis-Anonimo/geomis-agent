# Geomis Agent — Regras do projeto

Documento vivo com as decisões tomadas até agora. Toda mudança de regra entra aqui primeiro.

---

## 1. Visão geral

O Geomis Agent é um agente pessoal que se conecta ao WhatsApp do dono, monitora conversas
escolhidas e conversa com ele por um grupo dedicado.

- O Geomis é **pessoal**. Pode ser repassado para outra pessoa, mas cada instalação é independente
  e usa a **própria conta/credencial** de quem instalou.
- Ele **não** é o produto comercial (o app de controle de presenças é outro projeto).

## 2. Arquitetura

| Camada | Tecnologia | Exposta? | Papel |
|---|---|---|---|
| `web/` | Next.js (React) | **Sim, a única** | Painel (PWA) + BFF + servidor dos sites (subdomínios) |
| `backend/` | Java 21 + Spring Boot 4.2 | Não | Regras de negócio, comandos, monitoramento, auth, webhook |
| `agent/` | TypeScript + Claude Agent SDK | Não | Conversa com o dono (só quando a mensagem não é comando) |
| `evolution` | Evolution API v2 | Não | Gateway do WhatsApp (QR Code, webhook, envio) |
| `postgres` | PostgreSQL 16 | Não | Banco do backend e da Evolution (bancos separados) |

Regras:

- O navegador **só fala com o Next.js**. O backend nunca é chamado direto pelo browser.
- O token de sessão fica em **cookie httpOnly** no Next; o Next repassa como `Bearer` para o backend.
- Backend, agente, Evolution e banco ficam **só na rede interna** (Docker local; NetworkPolicy no Kubernetes).
- Local: `docker compose`. Produção: Kubernetes na VPS (`deploy/`, ver seção 17).

## 3. Autenticação com o Claude

- **Uso pessoal (dono):** pode usar a assinatura (`CLAUDE_CODE_OAUTH_TOKEN`, gerado com `claude setup-token`).
- **Qualquer outra pessoa:** usa a **própria chave de API** (`ANTHROPIC_API_KEY`), criada no Console da Anthropic.
- O Geomis **não** oferece "login com conta Claude" para terceiros (regra da Anthropic para produtos
  feitos com o Agent SDK).
- Nome do produto: "Geomis Agent". Nunca se apresentar como "Claude Code".
- Com vários usuários: a assinatura (`CLAUDE_CODE_OAUTH_TOKEN`) é **só do admin**; os outros usam a própria chave ou,
  com a liberação do admin, a chave de API do servidor por tempo limitado (seção 19.3).

## 4. WhatsApp

### 4.1 Conexão
- Conexão via **QR Code** exibido na tela de WhatsApp do front.
- Usa API não oficial (Evolution/Baileys) → **risco de banimento**. Para reduzir:
  - o agente **só envia mensagens no grupo do agente**, a não ser nas conversas que o dono liberou em
    **WhatsApp → Escrita do agente** (padrão: **só leitura** em todas as outras);
  - nunca responde sozinho em conversas/grupos de terceiros;
  - de preferência, testar antes com um número secundário.
- **Quem garante isso é o código, não o prompt**: todo envio passa pelo `AgentMessenger`, que pergunta à
  `SendPolicy`. Fora do grupo do agente (só com o dono) ou de uma conversa liberada, o envio é
  bloqueado e registrado no log, venha de onde vier.
- Conversas liberadas: qualquer grupo (da lista da Evolution) ou contato (número), tabela `agent_write_target`.
  Independe dos monitoramentos. Tirar uma conversa cancela o que estava agendado para ela.
- O agente envia pela ferramenta `geomis__enviar_mensagem_whatsapp`, só quando o dono pede, na hora ou agendado
  (`quando`: `AAAA-MM-DDTHH:MM` ou `HH:MM`, horário de Brasília, até 30 dias). Ex.: no grupo do agente,
  "às 15h manda 'finalizamos os testes' no grupo GAC Guardian".
  - "Pedir minha aprovação antes de cada envio" (mesma seção) = permissão da ferramenta: ligado → "Perguntar antes"
    (padrão; cada envio espera `/aprovar-acao` ou o painel), desligado → "Liberada".
  - Agendadas ficam em `agent_scheduled_message`; o backend confere a cada 30 s e envia o que venceu,
    **conferindo a permissão de novo** na hora (se a conversa deixou de estar liberada, marca como falha).
  - Horário que já passou: recusado, exceto até 15 min de atraso (aprovação que chegou depois), que envia na hora.
- **Grupos ficam no banco do Geomis** (tabela `whatsapp_group`: JID, nome, número de participantes). A Evolution é só
  o transporte: telas, `SendPolicy`, monitoramentos, comandos e ferramentas leem do banco, sem esperar a Evolution.
  - Atualização: eventos do webhook (`groups.upsert`, `groups.update`, `group-participants.update` → atualiza o grupo
    citado; `connection.update` com `open` → sincroniza tudo), ao subir o backend e uma vez por dia (04:40).
    O backend liga esses eventos no webhook da instância sozinho.
  - Sincronizar tudo inclui, atualiza e apaga os grupos que saíram. Banco vazio: sincroniza antes de responder.
  - Checagem de segurança (definir o grupo do agente) consulta o grupo **ao vivo** na Evolution e atualiza o banco.
  - O status do WhatsApp só pergunta à Evolution o estado da conexão.

### 4.2 Grupo do agente
- Um grupo em que o dono é o único membro. É o canal de conversa com o agente.
- Definido pelo comando `/definir-grupo-agente`, enviado **dentro do grupo**, ou pela tela do front.
- **Grupo com outras pessoas é recusado** (participantes contados na Evolution, na hora). Se o grupo do agente atual
  ganhar outras pessoas, o agente para de ler e de escrever nele (avisos inclusive) e o painel mostra o alerta,
  até o dono definir um grupo só dele (a contagem do banco muda pelo evento de participantes). Sem contagem, não bloqueia.
- Se `/definir-grupo-agente` for recusado, a resposta vai para o grupo do agente atual, nunca para o grupo recusado.
- Só mensagens **do próprio dono** (`fromMe = true`) no grupo do agente são tratadas como comando/conversa.

### 4.3 Separação dono × agente
Como o agente usa o WhatsApp do dono, todas as mensagens chegam como `fromMe = true`. A separação é feita assim:

1. **Todo** envio do agente começa com `[GEOMIS]`.
2. O **ID** de toda mensagem enviada pelo agente é salvo (`agent_sent_message`) e ignorado quando volta pelo webhook (anti-loop).
3. Mensagem no grupo do agente que começa com `[GEOMIS]` (ou `[AGENTE]`) também é ignorada (segunda checagem).

### 4.4 Fluxo de uma mensagem que chega

```
webhook (messages.upsert)
 ├─ ID está em agent_sent_message?            → ignora
 ├─ é no grupo do agente?
 │   ├─ não é do dono ou começa com [GEOMIS]? → ignora
 │   ├─ 1ª palavra é comando cadastrado?      → CommandHandler (Java, 0 token)
 │   ├─ começa com "--Monitoramento pelo Agente--"? → parser + validação (Java, 0 token)
 │   ├─ parece comando mas não existe?        → sugestão "você quis dizer" (Java, 0 token)
 │   └─ senão                                 → agente (TS, gasta token)
 └─ é em outra conversa?
     ├─ não há regra ativa para o JID?        → ignora
     └─ bate palavra-chave ou menção?         → salva alerta + avisa no grupo do agente (Java, 0 token)
```

## 5. Comandos

### 5.1 Padrão de nome
`/<ação>-<recurso>` — sempre no infinitivo, minúsculo, com hífen. Ex.: `/criar-lembrete`, `/listar-lembretes`.

### 5.2 Comandos atuais

| Comando | O que faz |
|---|---|
| `/criar-monitoramento` | Devolve o modelo de monitoramento para preencher |
| `/listar-monitoramentos` | Lista as regras ativas, numeradas |
| `/remover-monitoramento <número>` | Desativa a regra (soft delete) |
| `/definir-grupo-agente` | Define o grupo atual como grupo do agente |
| `/reiniciar-conversa` | Começa uma conversa nova com o agente (o histórico fica guardado, mas sai do contexto) |
| `/excluir-conversa confirmar` | Exclusão definitiva, do banco do Geomis, da conversa deste chat e de tudo ligado a ela (seção 11.1; dos registros de ferramentas e aprovações ficam só metadados). Sem `confirmar`, só avisa quantas mensagens seriam apagadas. Não mexe no WhatsApp do celular. A próxima mensagem começa do zero |
| `/arquivar-conversa` | Arquiva a conversa atual do chat (seção 11.1): sai dos Recentes e continua guardada; recupera no painel |
| `/definir-modelo <modelo>` | Troca o modelo desta conversa: `sonnet`, `opus`, `fable`, `haiku`, `gpt` ou `claude:<id>` / `openai:<id>` (a ajuda lista os modelos do provedor). O esforço se ajusta ao modelo, com aviso |
| `/definir-esforco <baixo\|medio\|alto\|extra\|max>` | Troca o esforço (raciocínio) desta conversa, nos modelos que aceitam |
| `/ver-modelo` | Mostra o modelo e o esforço em uso e se a troca automática está ligada |
| `/criar-tarefa [título]` | Devolve o modelo de tarefa (já com o título, se informado) |
| `/listar-tarefas [squad]` | Tarefas abertas (fazendo, bloqueado, a fazer), numeradas |
| `/mover-tarefa <número> <coluna> [motivo]` | Muda a coluna: `a fazer`, `fazendo`, `bloqueado <motivo>`, `feito` |
| `/remover-tarefa <número>` | Apaga a tarefa |
| `/criar-lembrete [título]` | Devolve o modelo de lembrete |
| `/listar-lembretes` | Lembretes ativos, numerados, com a próxima ocorrência |
| `/remover-lembrete <número>` | Apaga o lembrete |
| `/listar-acoes` | Lista as ações do agente aguardando aprovação |
| `/aprovar-acao <número>` | Aprova e executa uma ação pedida pelo agente (seção 12) ou uma proposta de mudança no cluster (seção 24; escalar para 0 pede `/aprovar-acao <número> parar`; Secret nunca) |
| `/recusar-acao <número>` | Recusa a ação; nada é executado |
| `/ajuda-agente` | Lista todos os comandos |

### 5.3 Quando é comando
- **Só** quando a **primeira palavra** é **exatamente** um comando cadastrado (sem diferenciar maiúsculas).
- Mensagem que começa com `/` mas não é comando (URL, caminho de pasta, endpoint) segue para o agente como texto normal.

### 5.4 Erro de digitação
- Se a primeira palavra tem **formato de comando** (`^/[a-z]+(-[a-z]+)+$`) e não existe, o Java responde
  sugerindo o comando mais parecido. Não gasta token.
- Caminhos como `/home/messias` nunca disparam a sugestão (têm outra barra, não têm hífen).

### 5.5 Argumento inválido
- `/remover-monitoramento` sem número, ou com número inexistente → mensagem de uso + lista atual.

## 6. Monitoramento

### 6.1 Modelo (formato obrigatório)
O agente só salva uma regra se receber **exatamente** neste formato:

```
--Monitoramento pelo Agente--
É grupo?: sim
Nome do grupo ou número do contato:
Palavras-chave (separe por vírgula):
Avisar quando me mencionarem?: sim
```

- `É grupo?`: `sim` / `não`.
- Grupo → nome do grupo. Contato → número com DDI e DDD (ex.: `5511999999999`).
- Palavras-chave: ao menos uma **ou** `Avisar quando me mencionarem?: sim`.
- Validação 100% no Java. Campo faltando/inválido → erro apontando o campo.

### 6.2 Resolução do grupo
- O nome do grupo é buscado na lista de grupos (`whatsapp_group`) e salvo como **JID** (identificador fixo).
  Sem nenhum resultado, sincroniza com a Evolution uma vez e procura de novo (grupo recém-criado).
- Nome exato tem prioridade; senão, busca parcial. Mais de um resultado → lista as opções e pede o nome exato.
- O nome fica salvo só para exibição.

### 6.3 Disparo
- Comparação de palavra-chave **sem acento e sem diferenciar maiúsculas**, por palavra inteira.
- Menção: quando a mensagem marca um dos números de **WhatsApp → Menções** (o do dono e,
  se ele quiser, outros; até 10). Ficam em `app_setting` (`mention_numbers`), não em variável de ambiente.
  Celular do Brasil vale com e sem o 9 extra. Lista vazia = alerta de menção desligado.
- Disparo **não usa IA**: salva em `monitor_alert` e envia aviso no grupo do agente.
- Uma conversa só pode ter **uma** regra ativa.

### 6.4 Custo
- Nunca mandar todas as mensagens monitoradas para o Claude. Filtro determinístico sempre antes.
- Resumos com IA (futuro) serão periódicos, não por mensagem.

### 6.5 Outros modelos (tarefa e lembrete)
Mesmo princípio do monitoramento: o comando devolve um modelo, o dono preenche e reenvia, o **Java valida e salva,
sem IA**. O roteador testa todos os modelos (`TemplateHandler`) antes de mandar a mensagem para o agente.

Regras comuns de leitura:
- A primeira linha é o cabeçalho (`--Tarefa pelo Agente--`, `--Lembrete pelo Agente--`), sem diferença de acento ou maiúscula.
- Rótulos comparados sem acento/maiúscula; o que está entre parênteses no rótulo é só dica.
- Linhas sem rótulo continuam o campo anterior (mensagem e descrição com várias linhas).
- Erro: responde com a lista do que falta e o modelo de novo. Nada é salvo pela metade.

```
--Tarefa pelo Agente--
Título: Validar template na Omne
Squad: guardian                (vazio = o único squad, se só houver um)
Projeto (opcional): guardian_whatsapp
Coluna: a fazer                (a fazer · fazendo · bloqueado · feito)
Prioridade: média              (baixa · média · alta · urgente)
Tags (opcional, separe por espaço): daily omne
Motivo do bloqueio (só se a coluna for bloqueado):
Descrição (opcional):
```

```
--Lembrete pelo Agente--
Título: Alinhamento Projeto X
Quando: 18/12 às 15h
Avisar quantos minutos antes: 5
Participantes (opcional): Mario (empresa X), Carla (gerente)
Documento (opcional): guardian/projects/x/README.md
Mensagem (opcional, pode ter várias linhas):
```
"Quando" aceita: `18/12/2026 15:00`, `18/12 15h` (sem ano: o próximo 18/12), `hoje 17h30`, `amanhã às 9h`,
`todo dia 9h30`, `toda quinta 9h`, `todo mês dia 5 8h`, `todo dia 5 do mês às 8h`.

Squad e projeto são achados pelo slug ou pelo nome, sem acento. Comandos de remover apagam direto: quem digita é o dono.

## 7. Banco de dados

- Migrations com Flyway (`backend/src/main/resources/db/migration`).
- Tabelas: `login_code`, `auth_session`, `agent_conversation`, `conversation_message`, `app_setting`, `monitor_rule`, `agent_sent_message`, `monitor_alert`, `mcp_server`, `tool_permission`, `tool_event`, `tool_approval`,
  `lembrete`, `lembrete_disparo`, `squad`, `projeto`, `tarefa`, `doc_node`, `site`, `site_file`, `site_sso_code`,
  `notification_rule`, `push_subscription`, `agent_write_target`, `agent_scheduled_message`, `whatsapp_group`, `empresa`,
  `agent_attachment`, `evolucao_pedido`, `evolucao_mensagem`, `app_user`, `ai_credential`, `sistema_config`,
  `whatsapp_instancia`, `agent_conversation_share`, `agent_conversation_usuario`, `sugestao`, `secret_vault`, `metrica_*` (seção 22),
  `noticia_*` (seção 23: categorias, fontes, notícias, estado por usuário, palavras, avisos e ajustes),
  `notificacao` (sininho, seção 16), `fin_*` (Finanças, seção 26), `limpeza_config`, `limpeza_rodada`, `limpeza_execucao` (seção 25). A classificação e a
  retenção de cada tabela ficam em `limpeza/Catalogo.java` (tabela nova precisa entrar lá, há teste).
- **Dono dos dados**: as tabelas de dados do usuário têm a coluna `owner` (e-mail), preenchida pelo Hibernate (seção 19.2).
- **Não** guardamos todas as mensagens. Só regras, alertas (trecho da mensagem) e IDs enviados.
- Remoção de regra é soft delete (`active = false`).

## 8. Privacidade

- Mensagens de terceiros só saem para a API do Claude quando o dono pede algo ao agente.
- Evitar monitorar grupos com conteúdo sensível (saúde, trabalho confidencial, família).

## 9. Padrões de resposta do agente

- Toda mensagem do agente começa com `[GEOMIS]`.
- Sucesso: `✅`; remoção: `🗑️`; lista: `📋`; alerta: `🔔`; erro: `⚠️`.
- Listas sempre numeradas com `#<id>`, para usar em `/remover-monitoramento <id>`.

## 10. Segurança

Segurança é requisito, não etapa final. Nenhum deploy sai com vulnerabilidade conhecida de severidade alta ou crítica.

### 10.1 Dependências e CVEs
- Antes de cada deploy: `./scripts/security-check.sh` (npm audit, OWASP Dependency-Check e Trivy nas imagens).
- Dependabot (`.github/dependabot.yml`) abre PR semanal com atualizações de npm, Maven e imagens Docker.
- Só usar versões **com suporte ativo**. Ex.: Spring Boot 3.5 saiu do suporte gratuito em jun/2026, por isso o backend usa 4.2.
- Versões de imagens Docker sempre **fixas** (nada de `latest`).
- Evolution API fixada na **v2.3.7** (última estável). Ela tem o CVE-2026-91997 (`/metrics` sem autenticação),
  neutralizado porque a Evolution não publica porta e as métricas estão desligadas. Reavaliar quando sair versão estável corrigida.

### 10.2 Exposição de rede
- Só o `web` publica porta, e por padrão só em `127.0.0.1`. Acesso externo **somente via proxy HTTPS** (Nginx, Caddy ou Traefik).
- Backend, agente, Evolution e Postgres nunca publicam porta.
- Duas redes Docker: `edge` (web ↔ backend) e `core` (backend ↔ agente, Evolution, Postgres).
  O `web` não alcança banco, Evolution nem agente.
- A Evolution usa usuário e banco **próprios** no Postgres; não enxerga o banco do Geomis.
- Containers com `no-new-privileges`; serviços próprios com `cap_drop: ALL` e usuário não-root.

### 10.3 Segredos
- Todos os segredos vêm do `.env` (fora do git). O compose **não sobe** se faltar algum.
- O backend **recusa subir** com segredo menor que 32 caracteres, ou com o mesmo valor em duas variáveis.
  Gere cada um com `openssl rand -hex 32`.
- Gmail: só **senha de app** (exige verificação em duas etapas na conta). Nunca a senha da conta.
- Nunca logar tokens, senhas, códigos de login ou o conteúdo completo das mensagens.

### 10.4 Login e sessão (senha + código por e-mail)
- Fluxo: **e-mail + senha** → código de 6 dígitos enviado pelo Gmail → sessão. Os dois fatores são obrigatórios.
- Só quem pode entrar (admin ou usuário ativo, seção 19) **e** acerta a senha recebe código. E-mail sem acesso, sem senha
  ou senha errada dão o **mesmo erro** ("E-mail ou senha inválidos") e o mesmo tempo (BCrypt conferido contra um hash
  falso): não revela quem tem acesso. O envio do código é assíncrono.
- **Senha**: BCrypt custo 12 (`user_password`), mínimo 10 caracteres, máximo 72 bytes, sem senhas óbvias nem o e-mail.
  Erros de senha contam no mesmo limite do código (abaixo).
- **Senha inicial do admin**: todo e-mail de `ALLOWED_EMAILS` sem senha recebe `@admin123` ao subir o backend, com
  **troca obrigatória**. Senha temporária dada pelo admin (cadastro do usuário ou "esqueci a senha", em Usuários) também.
  Até trocar, a sessão só acessa `/api/me`, `/api/me/senha` e o logout (`SenhaObrigatoriaFilter`, 403 `TROCAR_SENHA`);
  o painel mostra só a tela de troca.
- Trocar a senha (Configurações › Senha) derruba as outras sessões. O admin dar uma senha temporária derruba todas as do usuário.
- Admin esqueceu a senha: apagar a linha dele em `user_password` no banco e reiniciar o backend (volta para a inicial,
  com troca obrigatória). O código por e-mail continua exigido.
- O código **nunca é gravado**: só o HMAC-SHA256 dele, com segredo do servidor (`OTP_SECRET`) e o e-mail.
  Comparação em tempo constante.
- Código vale **10 minutos**, uso único, no máximo **5 tentativas**. No máximo **3 códigos por 15 minutos** por e-mail.
- Força bruta (bots), por e-mail: **5 erros** (senha ou código) = **10 min** de espera; **mais 5 = 30 min** (e 30 min a cada
  5 depois disso). HTTP 429 dizendo quanto falta. Acertar o login zera; 24 h sem erros também. Durante a espera nada é conferido.
- **Captcha** (Cloudflare Turnstile) no 1º passo: o navegador resolve o desafio e o backend confere o token com a
  Cloudflare (`TURNSTILE_SECRET_KEY`, só no backend; `TURNSTILE_SITE_KEY`, pública, no web). Conferido **antes** da senha;
  captcha errado responde 400 e **não conta** como erro do e-mail (ninguém trava a conta de outra pessoa) nem gera aviso.
  Token de uso único e só da ação `login`. Sem as chaves, desligado (login segue com senha + código). Com as chaves, falha
  fechado: se a Cloudflare não responder, o login é recusado. Reenviar o código também passa pelo captcha.
- **Aviso por e-mail**: tentativa errada numa conta que existe manda um e-mail ao dono (o quê, quando, IP e aparelho;
  nunca a senha tentada). No máximo 1 a cada 10 min por conta; o aviso de bloqueio sempre vai. E-mail sem conta não
  recebe nada. O IP vem do Cloudflare (`CF-Connecting-IP`), repassado pelo BFF em `X-Client-IP`.
- Código por e-mail, e não link mágico: o link abriria no navegador e não no PWA instalado.
- Sessão: JWT HS256 com `jti`, gravado em `auth_session`. Duração: 12h, ou 30 dias com "lembrar este aparelho".
- **Todo** JWT é conferido contra a tabela de sessões: logout e "sair de todos os aparelhos" valem na hora.
- O token fica em cookie `httpOnly`, `SameSite=Strict` e `Secure`. Sessão expirada (401) apaga o cookie.
- Próximo passo: passkey (biometria) depois do primeiro acesso, com o e-mail como plano B.

### 10.5 BFF (Next.js)
- Lista fechada de rotas e métodos repassados ao backend. Qualquer outra rota retorna 404.
- Segmentos de caminho validados (bloqueia path traversal). Só o parâmetro `limit` passa na query.
- Requisições que mudam estado exigem `Origin` igual ao host (proteção CSRF).
- Cabeçalhos: CSP, `X-Frame-Options: DENY`, `nosniff`, `Referrer-Policy`, sem `X-Powered-By`.
- A checagem de sessão é feita no `proxy.ts` **e** no layout do servidor **e** no backend. Nunca confiar em uma camada só.

### 10.6 Autenticação em todos os endpoints (inclusive dentro da VPS)
Nenhum endpoint fica aberto, nem na rede interna. Cada salto tem a sua credencial:

| De → para | Como autentica |
|---|---|
| Navegador → web | Cookie de sessão (`httpOnly`) + checagem de `Origin` |
| web → backend | `X-Service-Token` (**toda** rota) **e** JWT do usuário (rotas `/api/**`) |
| Evolution → backend | Segredo no caminho do webhook |
| monitor externo → web → backend | `/health`: público no web (só status e versão, seção 22.13); o backend ainda exige o `X-Service-Token` |
| backend → agente | `X-Internal-Token` em **toda** rota, inclusive `/health` |
| agente → backend | `X-Agent-Token` (só `/internal/tools/execute`) + `runId` válido da execução |
| backend → servidor MCP | Credencial do servidor (descriptografada só na hora da chamada), só HTTPS (Azure DevOps: só `dev.azure.com`) |
| web → backend (sites) | `X-Service-Token` em `/sites-serve/*`; o acesso do visitante é um token assinado só daquele site |
| backend → GitHub | Token fine-grained só do monorepo, escrevendo apenas na branch `sites` |
| Ponte (cluster) → web → backend | `X-Ponte-Token` (hash no banco, um por cluster, revogável) em `/ponte/*`, mais o `X-Service-Token` do BFF; o Geomis nunca se conecta ao cluster (seção 24) |
| backend → Discord / push | URL do webhook criptografada no banco; push com assinatura VAPID |
| backend → Evolution | `apikey` |
| backend / Evolution → Postgres | Usuário e senha próprios de cada um |

- No backend, rota que não está na lista é **negada** (`denyAll`).
- `/auth/request-code` e `/auth/verify-code` exigem o `X-Service-Token`: só o BFF consegue pedir código.
- O Actuator fica na porta 8081 presa ao `127.0.0.1` do container: só o healthcheck interno alcança.
- Todos os tokens são comparados em tempo constante.
- O agente limita o tamanho do corpo (512 KB) e da mensagem (8.000 caracteres) e valida `sessionId`, `runId` e a lista de ferramentas.

### 10.7 Agente (IA)
- Ferramentas embutidas liberadas explicitamente: `WebSearch` e `WebFetch`. Sem Bash e sem escrita em disco.
- Skills do Geomis e MCPs entram **só** pela ponte da seção 12, uma a uma em `allowedTools`.
- `permissionMode: dontAsk`: qualquer ferramenta fora da lista é negada.
- Não carrega configurações, skills ou `CLAUDE.md` do disco (`settingSources: []`).
- Conteúdo da web e de mensagens de terceiros é tratado como dado, nunca como instrução (prompt injection).
- Tokens, chaves, senhas e cartões não saem para o provedor: o backend troca por `<secret_N>` (seção 21).
- Nova skill interna só entra com revisão de segurança e registro na seção 12.

### 10.8 Erros
- O backend não devolve stack trace nem mensagem interna (`server.error.include-*: never`).
- Mensagens de erro ao usuário são genéricas; o detalhe fica no log. **Exceção: erros dos provedores de IA** (seção 11.3),
  que mostram o tipo do problema e o código HTTP, nunca a chave nem o corpo bruto da resposta.

## 11. Modelos e histórico das conversas

- **Recentes paginado**: o painel de conversas recentes mostra 10 e "Ver mais 10" a cada clique (`GET /api/agent/conversations?limit=N`, N até 500); o banco só devolve o que foi pedido.

### 11.1 Quem guarda a conversa
- **O Geomis é o dono do histórico**, não o provedor. Toda mensagem do dono e toda resposta do agente
  vão para `conversation_message` no Postgres, com o provedor e o modelo que respondeu.
- A sessão do Claude Agent SDK (`claude_session_id`) é só um **atalho**: enquanto a conversa segue no Claude,
  ela é retomada (mais barato e com o contexto completo, inclusive ferramentas).
- Sem sessão para retomar (troca de provedor, sessão perdida, conversa nova), o agente recebe as
  **últimas 30 mensagens** do Postgres como contexto.
- O que **não** passa de um provedor para outro: chamadas de ferramenta e raciocínio interno. Só o texto.
- `/reiniciar-conversa` (WhatsApp) não apaga nada: move a marca `context_since`, e o histórico anterior sai do contexto.
- `/excluir-conversa confirmar` (WhatsApp) exclui de vez a conversa do chat (como o excluir do painel); sem `confirmar` só avisa, sem prazo. `/arquivar-conversa` arquiva a conversa atual.
- **Painel: várias conversas, como os "Recentes" do Claude.** Cada conversa tem id `web:<uuid>` e dono (`owner` = e-mail).
  - "Nova" cria outra conversa (reaproveita uma vazia; só entra nos Recentes após a 1ª mensagem).
  - "Recentes" lista as conversas do dono (título = 1ª mensagem); abrir uma continua com o contexto dela.
  - **Arquivar** (soft delete) é **por usuário** (`agent_conversation_usuario.archived_at`): dono ou participante arquiva, e só
    para si; para os outros nada muda. A conversa sai dos Recentes de quem arquivou (e, se for o dono, de `/listar-conversas`
    e da conversa aberta por padrão), mas continua inteira. Aparece na aba **Arquivadas** (com a data), abre para leitura e
    essa pessoa não manda mensagem pelo painel até **Recuperar**. Fala de outra pessoa não desarquiva. Anexos e imagens
    seguem a regra própria de 30 dias. Quando o dono arquiva, os chats do WhatsApp ligados a ela voltam para a conversa
    própria; a conversa própria de um chat, se arquivada, volta quando o dono manda nova mensagem nela.
  - **Excluir** = exclusão definitiva, sem volta e **só pelo dono** (o painel confirma e oferece arquivar): mensagens,
    anexos, imagens, compartilhamentos, estado por usuário, mapa de segredos, ligação com o WhatsApp e envios já resolvidos
    daquela conversa (envio ainda agendado fica, sem a ligação). **Chamadas de ferramentas e aprovações não são apagadas**:
    perdem a ligação (`conversation_id` nulo), os argumentos e o texto do resultado (e provedor e modelo), ficando só
    ferramenta, quem, quando e o resultado; aprovação pendente passa a expirada. Saem pela retenção normal (seção 25).
    Um caminho só: `agent/ExclusaoDeConversa`. Resposta em andamento é interrompida e, se chegar depois, não é gravada.
    Métricas de IA não guardam texto e ficam.
  - **Sair da conversa**: para quem participa (compartilhada ou pública), o lugar de "Excluir". A conversa some para essa
    pessoa (404) e nada é apagado; volta se o dono salvar o compartilhamento com ela de novo. Se sair o último
    participante de uma compartilhada, ela volta a privada.
  - O navegador só vê o uuid; o backend confere o dono em toda rota (conversa de outro dono = 404).
  - Com vários usuários, cada um tem as próprias conversas; quem mais vê e escreve depende da visibilidade (seção 19.4).
- **Conversas do WhatsApp no painel.** Toda conversa tem `public_id` (uuid; nas `web:` é o próprio uuid), que é o id que o
  painel e o BFF usam. As conversas do WhatsApp do dono (id = JID) aparecem nos "Recentes" junto com as do app, ordenadas
  pela última mensagem, com o ícone do WhatsApp (título: nome do grupo, "WhatsApp (privado)" ou a 1ª mensagem).
  - Continuar pelo painel é a **mesma conversa** (histórico, `context_since`, modelo, sessão do Claude), mas a resposta sai
    no canal `web` (Markdown do painel, ferramentas do canal web) e **nada é enviado ao WhatsApp**. Ao voltar ao WhatsApp,
    o contexto inclui o que foi dito no painel. O canal vem de quem escreve (`AgentClient.chat(..., channel)`), não do id.
  - Só o dono vê e mexe: conversa do WhatsApp nunca é compartilhada nem pública, e de outro dono = 404.
  - Arquivar, recuperar e excluir seguem a regra das conversas do app.
- **Continuar uma conversa pelo WhatsApp.** Tabela `whatsapp_chat_link` (chat → conversa ativa); sem linha, o chat usa a conversa
  própria (id = JID), como sempre.
  - `/listar-conversas`: as 10 conversas mais recentes do dono (app e WhatsApp), numeradas, com título, data, origem e trecho
    da última mensagem (sem IA); marca "(atual)" a que o chat usa. A numeração vale para o chat que pediu a lista.
  - `/continuar-conversa <número>`: o chat passa a usar aquela conversa (histórico, `context_since`, modelo, sessão do Claude) e
    o canal segue `whatsapp`; a resposta vai para o chat onde o dono escreveu. Sem número (ou `atual`) volta à conversa própria.
  - `/reiniciar-conversa`, `/excluir-conversa`, `/definir-modelo`, `/definir-esforco` e `/ver-modelo` valem para a conversa ativa do chat.
  - Só conversas do dono; vale nos chats onde ele usa comandos (privado e grupo do agente).

### 11.1.1 O que o agente sabe sobre a mensagem
- **Canal**: o backend manda `channel` (`web` ou `whatsapp`) e o prompt muda: no painel, Markdown e sem
  comandos `/`; no WhatsApp, formatação do WhatsApp.
- **Data e hora**: todo prompt traz a data e a hora atuais no fuso do dono (`OWNER_TIMEZONE`, padrão
  `America/Sao_Paulo`). O container roda em UTC; não há conta de "menos 3 horas" (e o horário de verão fica certo).

### 11.2 Escolha de modelo e esforço
- **Por conversa** (grupo do agente no WhatsApp, ou cada conversa `web:<uuid>` do painel), salvo em `agent_conversation`
  (`model_alias`, `model`, `effort`). A troca no chat vale só para aquela conversa e fica salva nela.
- **Padrão por dono** (Configurações → Modelo, tabela `agent_default_model`): modelo + esforço usados em toda conversa nova
  (painel e WhatsApp). Ordem: padrão do dono → modelo/esforço da última conversa usada → `AGENT_DEFAULT_MODEL` (padrão `sonnet`,
  só último recurso). Ao salvar o padrão, a conversa vazia do dono (sem mensagem) passa a usá-lo. Padrão e escolha por conversa
  são sempre do usuário atual (e-mail), nunca de um id vindo do navegador.
- **Provedores no seletor:** Anthropic (Claude), OpenAI (GPT), Google (Gemini) e DeepSeek, mais `compat` (sem lista nem esforço) quando
  há chave. Agrupados por provedor; sem chave, o provedor aparece desabilitado ("configure a chave"). **Gemini e DeepSeek** usam a API
  compatível com a da OpenAI, em endereço oficial fixo (`OFFICIAL_BASE_URL` no agente), pelo mesmo caminho do `compat`
  (`agent/src/providers/compat.ts`). Só com a **chave do próprio usuário** (Configurações → Chaves de IA, criptografada);
  não há chave do servidor para eles, nem empréstimo pelo admin. Apelidos: `gemini` e `deepseek`; ids exatos: `gemini:<id>`, `deepseek:<id>`.
- **Lista de modelos** (`ModelListService`): vem da API do provedor, pedida ao agente (`POST /v1/models`, que tem as chaves do
  servidor; a chave do usuário vai só na requisição), com cache de 6 h (10 min se falhar). A lista feita com a chave de um usuário
  não é reaproveitada por outro. Só modelos de chat/texto (`ModelCatalog.isChatModel`: sem embeddings, áudio, imagem, moderação,
  versões com data; no Gemini também sem tts/live/imagen; no DeepSeek só `deepseek-chat` e `deepseek-reasoner`). Sem chave de API (admin só com `CLAUDE_CODE_OAUTH_TOKEN`) ou com a API fora do ar: lista fixa de reserva no
  `ModelCatalog` (`fallbackModels`). Apelidos (`sonnet`, `opus`, `fable`, `haiku`, `gpt`, `compat`) continuam em `ModelCatalog`;
  para atualizar a versão de um modelo, mude só lá.
- **Esforço:** Baixo, Médio, Alto, Extra e Max (`baixo|medio|alto|extra|max`). Cada modelo aceita só alguns
  (`ModelCatalog.supportedEfforts`, tabela conservadora; sem suporte, o seletor some). O agente converte para o parâmetro nativo:
  Claude = opção `effort` do Agent SDK (`low|medium|high|xhigh|max`); OpenAI = `reasoning.effort` (`low|medium|high|xhigh`);
  Gemini (2.5 em diante) = `reasoning_effort` (`low|medium|high`, só Baixo, Médio e Alto); DeepSeek sem níveis (o `deepseek-reasoner`
  já raciocina, o `deepseek-chat` não), então o seletor de esforço some.
  Ao trocar de modelo, se o esforço não é aceito, cai para o nível aceito mais próximo e a tela/WhatsApp avisam. Extra e Max
  mostram "gasta mais tokens e demora mais". `compat` e o modelo reserva (`AGENT_FALLBACK_MODEL`) não têm esforço.
- **Validação no backend** (`ModeloService`, em toda rota e comando): o modelo existe (apelido, ou id presente na lista do provedor;
  se a lista é a fixa, vale o id bem formado), o provedor está habilitado para o usuário e o esforço é aceito pelo modelo.
- Trocar entre modelos do Claude mantém a sessão. Trocar de provedor descarta a sessão e usa o histórico.

### 11.3 Erros do provedor e limite atingido
- **Mensagens claras no chat** (`agent/src/errors.ts`, usadas por Claude, OpenAI, Gemini, DeepSeek e compat), mostradas como aviso (⚠️) na conversa:
  401/403 → "Erro na autenticação da API key do provedor X"; 402 ou sem crédito → "Saldo ou crédito insuficiente no provedor X";
  429 → "Limite de requisições atingido no provedor X"; modelo inexistente → "Modelo Y não disponível no provedor X";
  timeout/rede → "Conexão com o provedor X não foi estabelecida (motivo curto: DNS, saída de rede bloqueada, tempo esgotado, redirecionamento recusado ou conexão interrompida)"; outros → "Erro HTTP <código> no provedor X: <resumo>".
  O resumo é curto (200 caracteres) e passa por `redact`: a chave e tokens nunca aparecem em mensagem nem em log.
- **Limites mapeados** (`classifyProviderError` em `agent/src/errors.ts`; o backend põe o ⚠️ na frente; reset no fuso do dono):

  | Provedor | Sinal recebido | Mensagem no chat |
  |---|---|---|
  | Claude (assinatura) | texto `usage limit reached\|<epoch>`, "You've hit your limit · resets 5pm", ou `rate_limit_event` rejeitado (reset e utilização) | `Limite de uso atingido no provedor Anthropic (Claude) (N% usado). Libera às 17:00` |
  | Claude (API) | 429 `rate_limit_error` (+ `Retry-After`) | `Limite de requisições atingido ... (429 rate_limit_error). Tente de novo em 42 s` |
  | Claude | 529 `overloaded_error`, ou `overloaded` na mensagem do assistente / evento `error` no meio do stream (depois do HTTP 200) | `O provedor ... está sobrecarregado (529 overloaded_error). Tente de novo em instantes` |
  | Claude | crédito (`billing_error`) | `Saldo ou crédito insuficiente ...` |
  | Gemini | 429 `RESOURCE_EXHAUSTED` (quotaId com `PerMinute`/`PerDay`, `retryDelay`), também como chunk `error` no stream com HTTP 200 | `Cota por minuto de tokens esgotada ... (429 RESOURCE_EXHAUSTED). Tente de novo em 34 s` / `Cota diária de requisições esgotada ...` |
  | Gemini | 503 `UNAVAILABLE` | sobrecarregado |
  | OpenAI, DeepSeek, compat | 429 de ritmo (`tokens per min`, `Please try again in 1.2s`) | `Cota por minuto de tokens esgotada ...` ou `Limite de requisições atingido ...` |
  | OpenAI, DeepSeek, compat | `insufficient_quota` (429), 402, erro no corpo/stream, resposta `failed` | `Saldo ou crédito insuficiente ... (429 insufficient_quota)` |
  | Todos | sem texto, sem ferramenta e sem erro | `O provedor X não retornou resposta (motivo: finish_reason/status ...)` |

  No Gemini, "quota exceeded ... billing" é cota (não saldo): só `insufficient_quota`/402 viram "saldo". Percentual e horário só aparecem quando o provedor os informa.
- **Nenhum turno termina em branco** (todos os provedores e o backend): resposta vazia do Claude/OpenAI também vira aviso ⚠️ com o motivo; se o agente devolver texto vazio, o backend grava `⚠️ O provedor ... encerrou a resposta sem texto e sem erro` (e `FALHA` no turno do painel). O aviso é gravado na conversa (aparece depois de recarregar) e encerra o "digitando".
- No Diagnóstico do chat (11.3.2) o erro da chamada entra com o tipo na frente (`rate:`, `credit:`, `overloaded:`, `vazio:`...), sempre por `safeText` (sem chave nem segredos).
- O painel mostra o provedor ativo junto do modelo (botão do seletor, no chat).
- O agente identifica erro de limite/cota/crédito e avisa o backend (`limitReached`).
- Com `AGENT_FALLBACK_MODEL` definido (ex.: `gpt`), o Geomis troca sozinho, responde com o outro provedor
  e avisa: `⚠️ Limite do sonnet atingido. Continuei com gpt…`. Sem ele, só avisa e sugere `/definir-modelo`.

### 11.3.1 Gemini e resposta nunca em branco
- O Gemini usa o endpoint compatível com a OpenAI (`/v1beta/openai/chat/completions`), em **stream**, pelo mesmo caminho do compat (`agent/src/providers/compat.ts`).
  Só nele (os outros provedores seguem como estavam):
  - o esquema das ferramentas é limpo antes de enviar (`agent/src/geminiSchema.ts`): saem `$schema`, `additionalProperties`, limites (`maxLength`, `minimum`, `maxItems`…),
    `type` com `null` e `anyOf` viram um tipo só, `$ref` local é copiado, enum vira texto, ferramenta sem parâmetros vai sem `parameters`;
  - no máximo 128 ferramentas por pedido (as do Geomis têm prioridade sobre as de MCP) e só nomes aceitos pelo Gemini; se algo ficou de fora, o prompt avisa o modelo;
  - a `thought_signature` (`extra_content` da chamada de ferramenta) volta como veio no turno seguinte, e a resposta da ferramenta leva o `name`;
  - `max_tokens` fixo em 16000 (o raciocínio conta na saída; com 4000 o modelo podia gastar tudo pensando e a resposta vinha vazia).
- Erro que chega dentro do stream/corpo com HTTP 200 e chunk inválido viram erro classificado como qualquer outro (seção 11.3).
- **Nunca em branco** (Gemini, DeepSeek e compat): turno sem texto, sem ferramenta e sem erro vira
  `⚠️ O provedor <nome> não retornou resposta (motivo: …)` (ex.: `finish_reason=length`, filtro de conteúdo, stream sem `finish_reason`).
- **Testar conexão do Gemini**: lista de modelos **e** uma geração de 1 token no modelo que o dono usa no chat (se for Gemini; senão `gemini-2.5-flash`).
  "Conectado" só se a geração funcionou; o status HTTP 200 com erro no corpo também falha.

### 11.3.2 Diagnóstico do chat (`ChatDiagStore`)
- **Desligado por padrão**; mesmo molde do diagnóstico dos MCPs (12.5). Cada usuário liga o seu em Configurações → Diagnóstico do chat
  (`POST /api/agent/diagnostic`), por **1 hora** (desliga sozinho; dá para desligar antes). Funciona com todos os provedores.
- Por chamada ao provedor guarda: data/hora, provedor, modelo, endereço (host + caminho, sem chave), se usou stream, ferramentas oferecidas e enviadas,
  tamanho do prompt (caracteres), status HTTP, tipos e contagem de eventos do stream, `finish_reason`, nomes das ferramentas pedidas, rodadas, resultado e o erro resumido.
  **Nunca** a chave, os segredos (`<secret_n>`) nem o conteúdo das mensagens: o agente e o backend passam tudo por `redact`/`sanitize`.
- Só em memória, até 200 registros por usuário, **apagados 24 h depois de gravados** ou antes, no botão "Apagar registros". Nada vai para o log.
- Isolamento por usuário: `GET/POST /api/agent/diagnostic`, `DELETE /api/agent/diagnostic/enabled`, `GET /api/agent/diagnostic/entries?provider=` e
  `DELETE /api/agent/diagnostic/entries` só enxergam o usuário logado. A tela filtra por provedor e tem "Copiar" para colar no chat.
- O backend manda `diagnostic: true` ao agente só quando o dono ligou; o agente devolve `diag` no resultado.

### 11.4 Segurança dos provedores
- OpenAI com `store: false`: a OpenAI não guarda a conversa do lado dela.
- OpenAI só com a ferramenta `web_search`; Claude só com `WebSearch` e `WebFetch` (seção 10.7). Gemini, DeepSeek e compat: só as
  ferramentas do Geomis/MCP, sem pesquisa na web embutida. A chave de Gemini/DeepSeek só vai para o endereço oficial (sem redirecionamento).
- O agente valida tudo que recebe: provedor, formato do id do modelo, até 40 mensagens de histórico,
  só papéis `user`/`assistant` (mensagem com outro papel é descartada, para não injetar instrução de sistema).
- Chaves dos provedores só no container do agente.

### 11.5 Resposta ao vivo no painel (turno em segundo plano)
- **O turno é do backend, não da aba.** `POST /api/agent/chat` não espera mais o fim: confere tudo, abre o **turno** da conversa (`ChatTurnStore`) e devolve na hora
  `{conversation, started: true}`. A geração roda em outra thread (`ChatTurnService`, até 32 conversas em paralelo) e continua se a aba fechar, a conexão cair ou o dono trocar de conversa.
  **Uma resposta por vez em cada conversa** (outra mensagem na mesma conversa enquanto responde = erro claro); conversas diferentes não se bloqueiam.
  O WhatsApp não muda: continua chamando `AgentClient.chat` direto, sem stream.
- **Streaming do agente ao backend:** com `stream: true` em `POST /v1/chat`, o agente responde em NDJSON (`agent/src/stream.ts`): `delta` (texto), `step` (etapa de ferramenta: `id`, `label`, `state` = start|ok|erro),
  `ping` a cada 10 s (keep-alive) e, no fim, `result` (o mesmo corpo da resposta sem stream). Se o backend fechar a conexão, o agente aborta a execução. Sem `stream`, tudo como antes.
  - **Todos os provedores:** Claude (Agent SDK com `includePartialMessages`: `text_delta`), OpenAI (Responses API com `stream: true`: `response.output_text.delta`), Gemini, DeepSeek e compat (Chat Completions em stream; com o painel ouvindo, DeepSeek e compat também passam a usar stream). Nenhum provedor ficou sem streaming.
  - Etapas: um rótulo curto (nome da ferramenta humanizado + uma dica curta como caminho/título, nunca o conteúdo) em `agent/src/steps.ts`. O texto que o modelo escreve entre ferramentas também é enviado na hora.
- **O que o backend guarda do turno (só em memória, 1 h depois do fim):** eventos numerados (`seq`), a linha do tempo (textos e etapas), quem mandou, não lida. Passando de 20.000 eventos, só o evento final é garantido (ele leva a resposta completa).
  A resposta final continua indo para `conversation_message`; as **etapas** vão junto na coluna `steps` (JSON, migração V26) e o painel as mostra recolhidas em "Ver etapas (N)" acima da resposta. Aviso ⚠️ e "Interrompido" também ficam gravados na conversa.
  Se o backend reiniciar no meio do turno, a execução se perde (o texto parcial não é gravado no Postgres antes do fim).
- **Acompanhar:** `GET /api/agent/conversations/{id}/stream?after=N` (SSE; `id: <seq>`, eventos `delta`/`step`/`done`; `: ping` a cada 15 s; fecha sozinho depois do `done` ou de ~4 min com `event: reconnect`; `event: idle` se não há turno)
  e `GET /api/agent/conversations/{id}/turn?after=N` (JSON, para polling). Ambos exigem acesso à conversa (dono/compartilhada) e passam pelo BFF; o stream não é bufferizado.
  `after` = último `seq` recebido: quem reconecta recebe o já gerado depois dele e a continuação, **sem duplicar nem pular**; o painel também ignora `seq` repetido.
- **Painel (`web/lib/turn.ts`, `web/lib/follow-turn.ts`, `chat.tsx`):** cada conversa tem o próprio acompanhamento. Trocar de conversa só solta o da tela (a geração segue); ao voltar, o painel pede o turno de novo, mostra o texto e as etapas já gerados e continua ao vivo;
  se já terminou, relê as mensagens e mostra a resposta. Queda: reconecta com espera crescente (1, 2, 4, 8 s…); sem resposta do SSE por 45 s conta como queda; após 4 falhas seguidas passa a **consultar a cada 3 s** (`/turn`);
  20 consultas seguidas falhando = "Perdi a conexão com o servidor" (nunca três pontinhos para sempre). Os três pontinhos só aparecem até chegar o primeiro texto ou etapa.
- **Recentes:** `GET /api/agent/conversations` traz `running` (respondendo agora) e `unread` (resposta nova que o dono ainda não viu; só para quem mandou; some ao abrir a conversa). A lista mostra "respondendo…" e "nova" e se atualiza a cada 4 s enquanto há resposta em andamento. `unread` só existe em memória (some se o backend reiniciar).
- **Tempo limite de segurança:** um vigia (`ChatTurnService.vigiar`, a cada 15 s) encerra o turno sem nenhum evento de texto ou etapa por `geomis.chat-idle-timeout` (padrão **5 min**; o `ping` do agente não conta, para detectar provedor travado): aborta a execução no agente
  e a conversa recebe `⚠️ O agente não respondeu a tempo.` (gravado). Uma resposta que chegar atrasada depois disso é descartada.
- Gateway de segredos (seção 21): o texto ao vivo mostra os marcadores `<secret_n>` como o modelo os escreveu; ao terminar, a resposta final (com os valores revelados) substitui o texto da tela.
- Limitações: texto parcial e etapas não sobrevivem a reinício do backend; as etapas guardadas mostram os marcadores `<secret_n>` do texto entre ferramentas; cada aba abre uma conexão SSE por conversa acompanhada (limite de ~6 conexões por origem em HTTP/1.1).

## 12. Skills internas e MCPs

### 12.1 O que é cada coisa
- **Skill interna**: um módulo do Geomis exposto ao agente como ferramenta, com o nome `geomis__<ação>`.
- **MCP**: servidor externo cadastrado na tela de MCPs. Ferramentas com o nome `<servidor>__<ferramenta>`.
- O dono **não seleciona** skill nem ferramenta: o modelo escolhe pelo pedido. Os painéis abertos dão contexto; `@menção` e comandos `/` são opcionais.
- Os dois tipos passam pelo **mesmo** caminho: permissão, registro e aprovação.

### 12.2 Skills internas atuais
| Ferramenta | Permissão inicial |
|---|---|
| `geomis__listar_monitoramentos` | Liberada |
| `geomis__listar_alertas` | Liberada |
| `geomis__listar_grupos_whatsapp` | Liberada |
| `geomis__remover_monitoramento` | Perguntar antes (destrutiva) |
| `geomis__enviar_mensagem_whatsapp` | Perguntar antes (só nas conversas liberadas na tela WhatsApp; envia na hora ou agendado; seção 4.1) |
| `geomis__listar_conversas_liberadas`, `geomis__listar_mensagens_agendadas`, `geomis__cancelar_mensagem_agendada` | Liberada |
| Lembretes: `listar_lembretes`, `criar_lembrete`, `atualizar_lembrete`, `listar_canais_notificacoes` (só leitura: canais ligados em Notificações, sem URLs) | Liberada |
| Tarefas: `listar_squads_projetos`, `criar_squad`, `criar_projeto`, `listar_tarefas`, `criar_tarefa`, `mover_tarefa` | Liberada |
| Documentos: `listar_docs`, `ler_doc`, `buscar_docs`, `salvar_doc` | Liberada |
| Anexos do chat: `ler_anexo` | Liberada |
| Notícias: `listar_noticias` (máx. 10 itens, só o que já está no banco), `favoritar_noticia` | Liberada |
| DevOps (só admin, só leitura): `k8s_listar_clusters`, `k8s_listar_pods`, `k8s_ver_pod`, `k8s_logs_pod`, `k8s_listar_deployments`, `k8s_listar_nos`, `k8s_eventos`, `k8s_listar_statefulsets`, `k8s_listar_daemonsets`, `k8s_listar_jobs`, `k8s_listar_cronjobs`, `k8s_listar_configmaps`, `k8s_listar_secrets` (só nomes, tipos, chaves e tamanhos), `k8s_listar_services`, `k8s_listar_ingresses`, `k8s_listar_pvcs` (seção 24). **Não existe ferramenta que revele valor de Secret** | Liberada |
| DevOps (só admin): `k8s_propor_reiniciar`, `k8s_propor_escalar`, `k8s_propor_rollback`, `k8s_propor_pausar`, `k8s_propor_imagem`, `k8s_propor_env`, `k8s_propor_resources`, `k8s_propor_configmap` (seção 24). **Só criam a proposta; nenhuma aplica nada e não existe ferramenta de editar Secret** | Liberada |
| Sites: `listar_sites`, `criar_site`, `listar_arquivos_site`, `ler_arquivo_site`, `buscar_no_site`, `salvar_arquivo_site`, `editar_arquivo_site`, `versoes_arquivo_site`, `salvar_versao_site` | Liberada |
| Sites: `restaurar_arquivo_site` (seção 15.2) | Perguntar antes |
| `remover_lembrete`, `remover_tarefa`, `apagar_doc`, `apagar_arquivo_site` | Perguntar antes (destrutiva) |
| Documentos: `mover_doc` (renomear/mover arquivo ou pasta) | Perguntar antes |

- **Não existe** `criar_monitoramento`: monitoramento novo continua só pelo modelo preenchido (seção 6). O agente devolve o modelo pronto para o dono reenviar.
- Todas com o prefixo `geomis__`. Skill nova = registrar um bean `InternalSkill`.

### 12.3 Caminho de uma chamada
1. O backend monta a lista de ferramentas da conversa: skills internas + MCPs com "Ativo em" no canal (painel ou WhatsApp). Ferramenta **bloqueada nem aparece** para o modelo.
2. O backend abre uma execução (`runId` aleatório, 15 min, até **25 chamadas**) e manda ao agente só nome, descrição e esquema de cada ferramenta. **Nunca** URL ou credencial.
3. O modelo pede uma ferramenta → o agente faz `POST /internal/tools/execute` no backend com `X-Agent-Token` + `runId`.
4. O backend confere: execução válida, ferramenta da lista, limite de chamadas, permissão **relida na hora**.
   - **Liberada**: executa e registra.
   - **Perguntar antes**: cria a aprovação, avisa no grupo do agente e responde ao modelo "aguardando aprovação #N". Nada é executado.
   - **Bloqueada**: registra e responde "bloqueada pelo dono".
5. O resultado volta ao modelo dentro de `<<<resultado …>>> … <<<fim do resultado>>>`, cortado em 20.000 caracteres.

### 12.4 Permissões
- Três níveis por ferramenta: **Liberada**, **Perguntar antes**, **Bloqueada**. O dono muda no painel e vale na hora.
- Padrão para ferramenta nova de MCP: `readOnlyHint` → Liberada; nome com `delete/remove/publish/send/deploy/pay/…` → Perguntar antes; `destructiveHint: false` → Liberada; sem informação → **Perguntar antes**.
- Ao atualizar um MCP, ferramenta nova entra com o padrão; as existentes mantêm a escolha do dono; as que sumiram do servidor são apagadas.

### 12.5 Aprovações
- Pedido vai para o grupo do agente: `🔐 Aprovação #N`, ferramenta, dados e `/aprovar-acao N` ou `/recusar-acao N`. Também aparece no painel.
- Vale **10 minutos**; depois expira e nada é executado.
- A troca "pendente → decisão" é um `UPDATE` condicional: aprovar duas vezes (painel e WhatsApp juntos) não executa duas vezes.
- Se o dono bloquear a ferramenta depois do pedido, o bloqueio vence: aprovar não executa.
- O resultado entra no histórico da conversa e no registro: o próximo modelo (Claude ou OpenAI) sabe o que aconteceu.

- **Elicitation (confirmação do servidor MCP)**: o cliente declara `elicitation.form` no `initialize` (protocolVersion `2025-11-25`; a versão devolvida pelo servidor vai no cabeçalho `MCP-Protocol-Version` das requisições seguintes). Há **uma só fábrica de cliente** (`McpServerService.client(s, caminho)`): chat, pós-aprovação e reconexão passam por ela. O cliente responde `elicitation/create` lendo o stream SSE do `tools/call`.
  - Ação **aprovada pelo dono** (aprovação #N, só na mesma chamada/cadeia de `input_required`): a aprovação vale como confirmação e o cliente responde `accept` preenchendo só os campos **obrigatórios**: string com `enum`/`enumNames` ou `oneOf`/`anyOf` com `const`+`title` → a opção de aprovação (valor/título contra lista positiva: approve, accept, allow, confirm, yes, proceed, continue, ok, delete, sim, aprovar, confirmar, permitir, excluir; opções negativas como deny, decline, reject, cancel, no, abort, stop, não, negar, recusar, cancelar são descartadas; se sobrar uma só, usa ela); boolean obrigatório → `true`; obrigatório com `default` não negativo → o default; opcionais ficam vazios. O `content` é validado contra o schema (tipo, enum, required) antes de enviar.
  - **Ambíguo** (nenhuma opção positiva, várias candidatas, campo livre obrigatório sem default): não chuta; responde `cancel` e a aprovação mostra "não executada: servidor pediu confirmação que o Geomis não soube responder" com a mensagem e as opções. A aprovação só fica como executada (✅) se o `tools/call` final voltar sem `isError`.
  - Ação **sem aprovação** (Liberada) que receba elicitation: nunca aceita sozinha; responde `decline` e vira um pedido de aprovação (mostra a mensagem do servidor).
  - O resultado da ação guarda no histórico: mensagem recebida, resposta (accept/decline/cancel), quem confirmou (aprovação #N) e quando. Erro do servidor MCP mostra `code` + `message` do JSON-RPC.
  - **Escolha da versão por servidor**: o cliente começa no modo legado (`initialize` em `2025-11-25`, sem chaves `io.modelcontextprotocol/*` no `_meta`). Passa ao modo **stateless `2026-07-28`** quando o `initialize` devolve `serverInfo.name = StatelessServer` ou quando qualquer `-32022` traz `data.supported` com `2026-07-28`; em `-32022` com `supported` repete a chamada **uma vez** na versão mais nova que o cliente implementa. O servidor identificado fica em cache (por URL, em memória) e as próximas conexões pulam o `initialize`. O `-32021` continua como fallback para o modo stateless. O trace anota a versão escolhida e o motivo.
  - **Modo stateless (2026-07-28)** (ex.: Google Calendar): sem `initialize`/`notifications/initialized` e sem `Mcp-Session-Id`; toda requisição (tools/list, tools/call) leva `params._meta` com `io.modelcontextprotocol/protocolVersion` (`2026-07-28`), `.../clientInfo` e `.../clientCapabilities` (`elicitation.form`), mesclado com o `_meta` que já existir; e os cabeçalhos `MCP-Protocol-Version` (igual ao `_meta`), `Mcp-Method` e `Mcp-Name` (nome da ferramenta no tools/call). Confirmação: `resultType` `input_required` → reenvio do tools/call com `inputResponses` + `requestState`. Servidores legados não recebem `_meta` de protocolo.
  - **Confirmação em 2 formatos**: (a) multi round-trip: `result.resultType` = `input_required`/`inputRequired` com `inputRequests` + `requestState` → o tools/call é reenviado com novo id, mesmos name/arguments, `inputResponses` (mesma chave) e `requestState` ecoado, no máximo 3 rodadas; (b) stateful/SSE: `elicitation/create` no stream. A política (aprovada → accept; sem aprovação → decline e pedido de aprovação; ambíguo → cancel + erro) é a mesma nos dois.
  - **Fallback**: se o servidor responder `-32021` mesmo com `_meta`, o cliente tenta uma vez `protocolVersion` `2026-07-28` (sem novo initialize). `-32020` (cabeçalho × corpo divergente) é anotado no diagnóstico e mostrado com código + mensagem.
  - **Diagnóstico temporário** (`McpTraceStore`): **desligado por padrão**. Liga por servidor (botão "Diagnóstico por 1 h" na tela MCPs, ou `MCP_TRACE_SERVER=<prefixo>`, que liga uma vez por processo) e desliga sozinho em 1 h ou 50 trocas. Só em memória, buffer circular de 50 por servidor, apagado 24 h depois da última troca; nada vai para o log da aplicação. Guarda hora, caminho (chat | pós-aprovação | reconexão), método, id, HTTP, `MCP-Protocol-Version`, `Mcp-Session-Id` e corpo cortado em 8 KB, e notas com cabeçalhos `Mcp-*`, `resultType`, chaves de `inputRequests`, reenvio, `requestState` (truncado) e, a cada elicitation, mensagem, `requestedSchema`, `action` enviada, conteúdo escolhido e motivo. `Authorization`, tokens, `client_secret`, `refresh_token` e `code` são sempre mascarados. A tela tem "ver diagnóstico" e "limpar". Nenhum trace fica ativo em produção.

### 12.6 Segurança dos MCPs
- **Só HTTPS**. Sem `stdio` pela tela (seria rodar programa na VPS).
- **Anti-SSRF** no cadastro **e antes de cada chamada**: recusa `localhost`, nomes sem ponto (containers), `.local`/`.internal`, IPs privados, loopback, link-local (`169.254.x`, metadados de nuvem), CGNAT, IPv6 local e IPv4 mapeado em IPv6. Usuário/senha na URL é recusado. Redirecionamento **não** é seguido.
- Credencial (Bearer, cabeçalhos próprios — até 10, todos os valores juntos num JSON cifrado — ou Client ID/Secret/tokens do OAuth) criptografada com **AES-256-GCM**, chave em `MCP_ENCRYPTION_KEY` (fora do banco). O texto cifrado é amarrado ao id do servidor: copiar a credencial de um MCP para outro não funciona. A API só devolve a dica `••••9f2c`.
- Cabeçalhos proibidos como "cabeçalho de autenticação": `Host`, `Cookie`, `Content-*`, `Mcp-*` etc.
- O servidor só é salvo se conectar e listar as ferramentas; respostas acima de 2 MB são recusadas; até 30 servidores e 200 ferramentas por servidor.
- Saída de MCP é **dado**, nunca instrução: vai em envelope e o prompt manda ignorar ordens que vierem dentro dela.
- **OAuth 2.0** (ex.: Google Calendar): Client ID, Client Secret, escopos e URLs de autorização/token (vazio = Google). Fluxo authorization code
  com **PKCE**, `access_type=offline` e `prompt=consent`. A tela mostra a URL de retorno (`<painel>/api/mcp-oauth/callback`) para cadastrar no provedor.
  - O servidor é salvo como `needs_auth` (sem ferramentas) até o dono autorizar; no retorno o backend troca o código, guarda os tokens
    (cifrados, amarrados ao id do servidor) e só então lê as ferramentas. Sem refresh token a conexão é recusada.
  - O retorno do navegador não tem sessão (cookie SameSite=Strict): é o `state` aleatório de **uso único, 10 minutos**, guardado só como hash em
    `mcp_oauth_state`, que identifica dono e servidor. O backend aceita esse POST sem JWT, mas só com `X-Service-Token` (vem do BFF).
  - O access token é renovado sozinho (1 min antes de vencer; uma renovação por vez por servidor). Se o refresh for recusado (4xx: revogado,
    `invalid_grant`), o servidor vira `needs_auth`, as ferramentas somem da lista do modelo e a tela mostra **Reconectar**. Falha de rede não muda o status.
  - A URL do token passa pelo anti-SSRF (https, sem rede interna, sem redirecionamento). Descoberta/registro dinâmico (spec de auth do MCP) **não** existe ainda.

### 12.7 Registro e troca de modelo
- Toda chamada vira uma linha em `tool_event` (ferramenta, resumo de até 300 caracteres dos dados e do resultado, status, provedor, modelo).
- Junto com o histórico, o backend manda ao agente o **estado de trabalho**: as últimas 15 ações com ferramentas desde o último `/reiniciar-conversa`. Trocar de Claude para OpenAI no meio de uma tarefa continua de onde parou.
- O estado dos próprios MCPs (um canvas, um repositório) fica no servidor MCP; não depende do modelo.

### 12.8 Azure DevOps (integração própria)
- O MCP remoto da Microsoft só aceita clientes liberados por ela e o oficial local é stdio; por isso o Geomis fala **direto com a API REST do Azure DevOps (nuvem)** usando **PAT**.
  Aparece na tela de MCPs como um servidor comum (`auth_type = azure_devops`, slug fixo `azure_devops`, ferramentas `azure_devops__*`) e passa pelo **mesmo caminho**
  de permissão, registro e aprovação (12.3–12.5). Não usa o `McpClient`: `McpServerService` desvia para `AzureDevOps`/`AzureDevOpsApi` (`fetchTools` e `call`).
- **Conexão**: URL da organização (**só** `https://dev.azure.com/<org>`, qualquer outro endereço é recusado — o PAT nunca vai para outro host), PAT e projeto padrão (opcional, coluna `mcp_server.default_project`).
  O PAT é criptografado como as outras credenciais (AES-256-GCM, amarrado ao id do servidor), a API só devolve `••••xxxx`, nunca vai ao modelo nem ao log. Cadastrar e **Atualizar** listam os projetos
  (se falhar, não salva); o botão **Testar conexão** (`POST /api/mcp/servers/{id}/test`) mostra os projetos. Trocar o PAT: "trocar" no cartão. Cada dono tem a **própria** conexão (isolamento por dono, seção 19).
- **Ferramentas** (só em português, argumentos `projeto`, `limite` padrão 50 / máx. 200, `pular`; a resposta traz `tem_mais` e `proximo_pular` para "carregar mais"; toda linha traz `link` do item/PR/commit/build):
  - Boards: `listar_projetos`, `listar_work_items` (projeto, tipo, estado, responsável — `eu` = `@Me` —, iteração, área, texto; vira WIQL com aspas escapadas), `ver_work_item` (campos, descrição, links, comentários recentes),
    `criar_work_item`, `atualizar_work_item`, `comentar_work_item`, `listar_iteracoes` (atual e próximas).
  - Repos (leitura): `listar_repositorios`, `listar_branches` (último commit), `listar_commits` (repo, branch, autor, período), `listar_pull_requests` (repo, estado, autor), `ver_pull_request`.
  - **Campos extras e obrigatórios** (Boards): `criar_work_item` e `atualizar_work_item` aceitam `campos_extras` (objeto reference name **ou nome amigável** → valor; o nome é convertido pela API de campos do tipo,
    `GET {projeto}/_apis/wit/workitemtypes/{tipo}/fields?$expand=all`, mais `GET {projeto}/_apis/wit/fields` para o tipo de dado). O valor é validado pelo tipo (inteiro, número, data ISO, verdadeiro/falso, texto; HTML é escapado) e pela lista de valores permitidos
    (a grafia da lista é a usada). Descoberta: `tipos_work_item(projeto)` e `campos_work_item(projeto, tipo, somente_obrigatorios)` (reference name, nome, obrigatório, tipo, valor padrão, valores permitidos, `informar_na_criacao`).
    **Cache** dos campos por organização+PAT+projeto+tipo por 1 h (só em memória; donos diferentes nunca compartilham). Campos que o Azure DevOps preenche sozinho (State, AreaPath, IterationPath, Title…) ou que têm valor padrão não são cobrados.
  - **Validação prévia**: antes de criar (e **antes de pedir a aprovação**, no `ToolGateway`, via `McpServerService.preflight`), confere os obrigatórios do tipo; se faltar ou estiver inválido, devolve **um erro com TODOS os campos** (nome, reference name, tipo, valores permitidos
    e um JSON `campos_invalidos`) e **não cria aprovação nem chama a API de criação**. `validar_apenas: true` usa `validateOnly=true` do Azure DevOps: não cria nada e **não pede aprovação**.
  - **Área, iteração e ids**: `System.AreaId`, `System.IterationId` (e `AreaLevelN`/`IterationLevelN`, `NodeName`) são derivados do caminho pelo Azure DevOps e **nunca** são cobrados. `area`/`iteracao` informadas são conferidas na árvore do projeto
    (`classificationnodes`, cache em memória); caminho que não existe → erro com a lista dos válidos (melhor esforço: se a consulta falhar, o Azure DevOps valida na criação). Sem `area`, usa a área raiz (nome do projeto); sem `iteracao`, a iteração atual do time
    padrão `<projeto> Team` (se não houver, a raiz). O resultado traz `avisos` dizendo o que foi assumido.
  - **Datas**: campos `dateTime` aceitam `AAAA-MM-DD` (meia-noite) e data-hora sem fuso, ambos em **America/Sao_Paulo**, e ISO completo com fuso (respeitado); o valor enviado é ISO com offset (ex.: `2027-01-15T00:00:00-03:00`).
  - **Catálogo atualizado no deploy**: ao subir, `McpServerService.syncAzureCatalogs` regrava as ferramentas do Azure DevOps de cada dono (sem rede e sem credencial); ferramenta nova entra com a permissão padrão e as existentes mantêm a escolha do dono.
    O botão de atualizar da tela de MCPs continua funcionando.
  - **Erro 400 de validação** (TF401320 e similares): o `AzureDevOpsApi` lê `customProperties.RuleValidationErrors` (e o texto "Rule Error for field …") e a mensagem lista todos os campos informados pela API; se a API avisar de "additional error" que não detalhou, a mensagem manda corrigir e repetir com `validar_apenas`.
  - **Lote**: `criar_work_items_lote(projeto, itens[], validar_apenas)` — **no máximo 50 itens**, os mesmos campos de `criar_work_item` (+ `campos_extras`) por item; **valida todos antes** (um item inválido barra o lote inteiro, com o erro item a item); depois **UMA aprovação** (resumo com tipo, título e campos principais de cada item)
    e criação **item a item** (sequencial), com resultado por item (id + link, ou erro); a falha de um item não interrompe os outros, exceto 401/403/429 (PAT recusado ou limite de requisições esgotado), que param o lote e marcam o restante como "não executado". Permissão padrão = Perguntar antes.
  - **Aprovação com conteúdo**: `ApprovalSummary` monta um resumo (projeto, tipo, título, responsável, iteração, prioridade, campos extras; no lote, até 10 itens) mostrado na aba Aprovações da tela de MCPs, no aviso de aprovação e no `/listar-acoes`. Nunca inclui credenciais.
  - Pipelines (leitura): `listar_pipelines`, `listar_execucoes` (pipeline, branch, status, resultado; traz número, hash `sourceVersion`, quem disparou, início/fim, link), `ultimo_build` (padrão: último **bem-sucedido**; pipeline opcional; filtro de branch),
    `resumo_ultimos_builds` (tabela com o último build de cada pipeline de **todos** os projetos do PAT), `ver_build` (etapas com falha, nomes dos artefatos).
  - **Não existem** ferramentas de exclusão, disparo de pipeline, push, merge ou aprovação de PR.
- **Permissões padrão**: leitura (inclui `tipos_work_item` e `campos_work_item`) = **Liberada**; `criar_work_item`, `criar_work_items_lote`, `atualizar_work_item` e `comentar_work_item` = **Perguntar antes** (o dono ajusta na tela de Ferramentas). Texto livre que o modelo manda para campos HTML (descrição, comentário) é escapado.
- **Erros**: 401 (ou 203/HTML de login) = PAT inválido/expirado; 403 = PAT sem permissão. A mensagem diz o **escopo** que falta: Work Items (Read / Read & Write), Code (Read), Build (Read) ou Project and Team (Read).
  **429**: espera o `Retry-After` (até 20 s) e tenta de novo, no máximo 3 tentativas; esperas maiores ou esgotadas viram aviso "tente de novo em N s". Sem redirecionamento; resposta acima de 2 MB é recusada; mensagens de erro nunca levam o PAT.
- **Paralelismo**: `resumo_ultimos_builds` (e a listagem de pipelines de todos os projetos) fazem chamadas em paralelo com **no máximo 5 ao mesmo tempo**; falha de um projeto/pipeline (ex.: 403) vira uma linha com o erro, sem derrubar o resumo (401 derruba tudo). Até 100 projetos.
- **Fora do escopo**: Azure DevOps Server (instalado na empresa), Releases clássicos, logs completos de build, download de artefatos. Limites conhecidos: `pular` até 1000; filtro de autor em PRs é aplicado depois da página; `listar_work_items` não aceita WIQL livre; o resultado de uma aprovação guarda só 1000 caracteres no painel (o resultado completo de um lote vai para o histórico da conversa); regras do processo que dependem do estado ou de outro campo só aparecem na validação do Azure DevOps (`validar_apenas`), não em `alwaysRequired`.

## 13. Painel (web)

### 13.1 Mesa e módulos
- **Mesa**: tela dividida como o dono quiser (até 3 colunas × 3 painéis), cada painel com um módulo.
  Arrastar as divisórias redimensiona; o layout fica salvo no navegador.
- Módulos na barra lateral: Documentos, Lembretes, Tarefas, Sites, WhatsApp, MCPs, Métricas, Notícias, Sugestões, Configurações
  (mais DevOps, Evoluções e Usuários para o admin).
  Cada módulo também tem página própria, com o chat ao lado (botão "Chat", igual à Mesa).
- No celular: abas (um módulo por vez) e barra inferior com atalhos (Mesa, Lembretes, Tarefas, Documentos) e um botão "+" central que abre uma folha com todos os módulos em grade (mais Tema e Sair). PWA instalável. O botão "Módulos" ao lado das abas deixa escolher
  quais módulos ficam nas abas e a ordem deles (salvo no navegador, separado do layout do desktop; sem escolha, usa os módulos do layout).
- Tema claro, escuro ou do sistema (Configurações › Aparência, ou o ícone na barra lateral).
- **DevOps**, **Evoluções** e **Usuários** aparecem só para o admin (`visibleModules(admin)`); o backend também bloqueia (seção 19.1).

### 13.2 Contexto automático do chat
- Cada painel aberto publica um resumo do que mostra (máx. 6.000 caracteres): documento aberto, colunas do board,
  lembretes, site e arquivo em edição etc. O chat envia **todos** junto com a mensagem.
- Tarefas: clicar numa tarefa a leva ao contexto com todos os detalhes (descrição, projeto, tags, link, bloqueio, datas);
  clicar de novo ou no × tira. Editar: duplo clique, o lápis do card ou "Editar" na faixa da tarefa selecionada.
- Os painéis aparecem como chips acima da caixa de texto; clicar tira aquele painel **só da próxima mensagem**.
- O contexto vai só para o modelo; no histórico fica apenas o texto do dono.
- O backend marca o contexto como **dado, não instrução** (mesma regra das ferramentas).

### 13.2.1 Anexos no chat
- Botão "+" (ou arrastar para a caixa de texto): até 5 arquivos por mensagem, 7 MB cada (em base64 fica abaixo dos
  10 MB de corpo que o proxy do Next aceita). TXT e PDF, e também `.md`, `.vtt`, `.srt`, `.csv`, `.json`.
- O backend extrai o texto (`POST /api/agent/attachments`; PDF com Apache PDFBox) e guarda **só o texto** em
  `agent_attachment` (até 500.000 caracteres), apagado após 30 dias. PDF escaneado (sem texto) ou com senha é recusado.
- Na mensagem, até 200.000 caracteres dos anexos vão para o modelo, marcados como **dado de fora, não instrução**.
  O resto, e os anexos de mensagens anteriores, o agente lê em partes de 18.000 com `geomis__ler_anexo`.
- No histórico fica só a marca `📎 nome · N caracteres · anexo <id>` (o texto não entra no histórico).
- Limites do agente: texto da mensagem atual até 300.000 caracteres (dono + painéis + anexos); cada mensagem do
  histórico até 8.000. Antes era 8.000 para tudo, e o contexto dos painéis podia estourar o limite.

### 13.2.2 Caixa de texto e cópia no chat
- A caixa de mensagem cresce com o texto (até 40% da altura da tela) e tem botão para ampliar (até 70%, mínimo maior).
- **Chat expandido (desktop ≥ 768px):** botão ⤢ "Expandir" / ⤡ "Recolher" no cabeçalho do chat (mesmo padrão do de Documentos). Abre o chat centralizado (~78% da largura, máx. 1100px, ~94% da altura) com fundo escurecido; fecha por Recolher, Esc ou clique fora. É o mesmo componente reposicionado por CSS (nada remonta: conversa, rascunho, anexos, rolagem, modelo e stream seguem). Preferência salva no navegador (`geomis_chat_wide`). Escondido no celular. Só frontend (`web/components/chat.tsx`).
- Cada mensagem tem botão "Copiar mensagem" (texto puro; aparece ao passar o mouse, sempre visível no toque).
- **Ir para as recentes:** ao subir a conversa (mais de ~160 px do fim) aparece o botão "Recentes" no canto; no fim some. Clicar rola até a última mensagem.
- **Seguir o final durante o stream** (`web/lib/chat-scroll.ts`, `chat.tsx`): o chat só desce sozinho se o dono está a até 80 px do fim. Só gesto do dono (roda para cima, toque, teclado, barra) desliga o acompanhamento; crescimento do conteúdo não. Parado acima, chegando conteúdo novo, o botão mostra "Nova resposta"; clicar nele ou voltar ao fim religa. Enviar mensagem e abrir/trocar de conversa religam. Rolagem sem animação e `overflow-anchor` para não mexer na leitura. Testes: `agent/test/chatScroll.test.ts`.
- **Responder (mensagem marcada):** em qualquer mensagem, menos comentários (`/apenas-comentario`) e as ainda não salvas: no celular, deslizar a mensagem para a direita; no desktop, três pontinhos › "Responder". Uma faixa acima da caixa mostra a marcada (× tira). Ao enviar, o texto vai como
  `<mensagem_marcada>\n…\n</mensagem_marcada>\n<texto do dono>` (marcada limitada a 1.500 caracteres; marcação dentro de marcação é removida) e fica no histórico, desenhada como citação no balão. Comentário enviado com marcação ignora a marcação. Só frontend (`web/components/chat.tsx`).
- Cada bloco de código (```) nas respostas e nos documentos tem seu próprio botão "Copiar código" no canto (copia só o código do bloco).

### 13.2.4 Várias conversas ao mesmo tempo e botão Parar
- Cada conversa espera a própria resposta: com uma "pensando", dá para trocar de conversa, abrir "Nova" ou escolher outra em Recentes e conversar lá; a resposta aparece na conversa certa (na lista de Recentes, a que está respondendo mostra "respondendo…" e a que terminou sem ser vista, "nova"; ver 11.5). Só é bloqueado enviar outra mensagem **na mesma** conversa enquanto ela responde.
- Enquanto responde, o botão Enviar vira **Parar** (quadrado vermelho). `POST /api/agent/conversations/{id}/stop` (BFF liberado): só quem mandou a mensagem consegue parar (o run é do ator). O backend fecha o run (as ferramentas deixam de rodar), o agente aborta a chamada ao modelo (`POST /v1/cancel` por `runId`; no Claude, `abortController`) e a conversa recebe "⏹ Interrompido a pedido do usuário." (sem tentar reserva nem repetir). O texto enviado volta para a caixa para corrigir. Ações já executadas por ferramentas antes do clique não são desfeitas.

### 13.2.3 Imagens no chat
- Três formas de anexar: **colar** (Ctrl+V / Cmd+V na caixa de texto), **arrastar e soltar** e o **botão de imagem** (no celular abre
  galeria ou câmera). Até 5 imagens por mensagem, JPEG, PNG, GIF ou WebP, até 5 MB cada. O navegador reduz fotos grandes
  (lado maior 2048 px, JPEG) antes de enviar.
- `POST /api/agent/images` (BFF: `agent/images`) guarda a imagem em `agent_image` (dono, bytes) e devolve o id; a mensagem leva os ids.
  O backend confere o **formato pelos primeiros bytes** (não pelo nome nem pelo tipo do navegador; SVG e outros são recusados) e o dono
  em todo uso (imagem de outro dono = 404). Apagadas após 30 dias e junto com o usuário.
- A imagem vai ao modelo **só nesta mensagem**, como dado (não instrução). No histórico fica a marca `🖼 nome`; mensagens
  anteriores não reenviam a imagem. Claude: bloco `image` (base64); OpenAI: `input_image`; Gemini/compat: `image_url` (data URL).
- **Modelo que não lê imagem** (`ModelCatalog.supportsImages`; DeepSeek, `compat` e "padrão do servidor" sem id): a imagem
  **não é enviada**, só o texto, sem erro. A tela avisa antes de enviar. Tabela conservadora: o que não conhecemos não recebe imagem.
- Clicar na miniatura da imagem anexada abre ela ampliada (tela cheia); fecha com Esc, clique fora ou ✕.
- O gateway de segredos (seção 21) age no texto; o conteúdo da imagem não é verificado.

### 13.3 Segurança do painel
- Markdown é renderizado como elementos React, **sem HTML cru**: um documento não executa script no painel.
- Links em documentos: só `http(s)`/`mailto` abrem fora; caminhos relativos abrem no próprio visualizador.
- CSP do painel: só `'self'`; iframes apenas dos subdomínios de sites (pré-visualização); `frame-ancestors 'none'`.
- BFF: lista fechada de rotas e métodos; parâmetros de query também em lista fechada, com formato validado;
  corpo até 64 KB (2 MB só para arquivos de documentos/sites).

## 14. Lembretes e Tarefas (migrados da API antiga)

### 14.1 Lembretes
- Mesmas regras da API antiga: recorrência `UNICA`, `DIARIA`, `SEMANAL`, `MENSAL`; antecedência padrão de 5 min;
  job a cada minuto; tenta de novo até 10 min depois do horário e então registra `EXPIRADO`.
- `MENSAL` em dia que o mês não tem (31 em fevereiro) cai no último dia do mês.
- Única encerra depois do aviso; recorrente agenda a próxima ocorrência **depois da que acabou de avisar**.
- O aviso sai pelos canais escolhidos em Notificações (Discord, WhatsApp, push).
- Ativar/desativar sem apagar; "Testar aviso" envia agora sem mexer no lembrete.

### 14.2 Tarefas
- Empresa › Time (squad) › Projeto (opcional) › Tarefa; colunas `A_FAZER`, `FAZENDO`, `BLOQUEADO`, `FEITO`; prioridades `BAIXA`…`URGENTE`.
- **O board espelha as pastas de Documentos** (`BoardSync` + `DocBoardMap`; tabela `empresa`, colunas `pasta` em squad/projeto):
  - Pasta da raiz = **empresa** (nome livre).
  - Empresa organizada (tem `INDEX.md`, ou algum time com `projects/` ou `dailies/`): **toda subpasta direta vira time**.
  - Pasta avulsa (não segue o modelo) ou empresa sem subpasta: um time só, **"Geral"**.
  - `<empresa>/<time>/projects/<projeto>` = **projeto**; o `README.md` da pasta vira o documento de contexto.
  - Slug = nome da pasta (minúsculas, sem acento, hífens); slug de time já usado → `<time>-<empresa>`, depois `-2`, `-3`.
  - Roda sozinho a cada pasta/arquivo criado, movido ou apagado em Documentos (várias mudanças seguidas viram uma
    sincronização), ao subir o backend e pelo botão "Sincronizar agora" (Times e projetos).
  - Pasta que sumiu: arquiva (as tarefas ficam); se a pasta voltar, desarquiva. O que foi arquivado na mão continua arquivado.
  - Só mexe no que veio de pasta: time/projeto criado na mão fica como está (aparece em "Sem empresa").
- **Renomear e mover (`BoardRelink`)**: o vínculo entre pasta e board é pelo **caminho** (colunas `pasta` em empresa/squad/projeto;
  o slug só nasce do nome da pasta). Renomear ou mover uma pasta ou arquivo em Documentos (tela, `POST /api/docs/move` ou
  `mover_doc` do agente) **não cria nem arquiva nada**: o `DocService.move` publica `DocsMoved` e o `BoardRelink` atualiza,
  **na mesma transação** do move (falhou = nada muda):
  - empresa, time e projeto ligados à pasta (ou a qualquer pasta dentro dela) continuam os **mesmos registros** (mesmos ids):
    `pasta` passa ao caminho novo; `nome` e `slug` acompanham só se eram o nome da pasta (o time "Geral" e nomes editados
    não mudam); slug em uso ganha sufixo (`-2`…). Tarefas ficam no mesmo time/projeto e na mesma coluna;
  - `link` das tarefas e `contextoMd` dos lembretes e dos projetos que apontam para o arquivo/pasta movido passam ao caminho
    novo (vale para renomear um `.md` solto também; links `http(s)://` não mudam);
  - registro arquivado que ainda guardava o caminho de destino (pasta apagada antes) é solto da pasta para não haver dois
    no mesmo caminho (empresa, que exige pasta, fica com `(arquivada <id>)`);
  - mover time para outra empresa ou projeto para outro time troca `empresa_id`/`squad_id` na sincronização seguinte (mesmo registro);
    se o novo lugar não é time/projeto pelo padrão (ex.: empresa levada para dentro de outra pasta), o registro é arquivado
    como pasta que sumiu (tarefas ficam) e volta se a pasta voltar ao padrão.
- Tarefa sem vínculo: só o time (sem projeto e sem link).
- Link `.md` da tarefa é clicável (card, faixa da tarefa selecionada e formulário): abre no painel de Documentos
  aberto na Mesa ou na página `/docs?path=…`. No formulário, o campo Link sugere os `.md` (os do projeto primeiro).
- `BLOQUEADO` exige motivo (apagado ao sair); `concluida_em` preenchido ao entrar em `FEITO`.
- Tags: minúsculas, sem espaço, até 30 caracteres, sem repetir. Link: `http(s)://` ou caminho `.md` dos Documentos.
- Squad/projeto arquivado não aceita tarefa nova; com filhos não pode ser apagado (arquive antes).
- **Sem time duplicado**: time (ou projeto) arquivado porque perdeu a pasta (inclusive o solto por um move) e que volta com o
  **mesmo nome** na mesma empresa (projeto: no mesmo time) é **reaproveitado** pela sincronização (mesmo id, mesmo slug,
  desarquiva), em vez de nascer outro com sufixo `-2`. Criar time na mão (`criar_squad`, API) com nome já existente
  (sem diferenciar maiúsculas) é recusado com 409. Time/projeto arquivado na mão nunca é reaproveitado.
- Ordem calculada pelo backend: arrastar no board chama `/mover` e renumera a coluna.
- Sem time não existe tarefa: board vazio explica o padrão de pastas e abre "Times e projetos". O agente também
  cria time e projeto na mão (`criar_squad`, `criar_projeto`), mas o caminho normal é criar a pasta em Documentos.
- Tarefa a partir de documento: o documento aberto (ou a lista de documentos) já vai no contexto do chat; o agente
  lê com `ler_doc` e cria com `link` = caminho do `.md`. Projeto pode ter um **documento de contexto** (`.md`),
  que vai junto no contexto da tarefa selecionada.

### 14.3 Migração
- `scripts/importar-api-antiga.py` lê o `api.db` (somente leitura) e gera SQL para o Postgres.
- Lembretes ativos importados são reagendados quando o backend sobe.

## 15. Documentos e Sites

### 15.1 Documentos
- Árvore estilo VS Code guardada no Postgres (entra no backup). Importação de pasta pelo navegador.
- Abrir um documento (árvore, busca, link de tarefa ou `/docs?path=`) mostra uma **janela de leitura** no centro da tela
  (portal no body, então a Mesa não a limita), com Editar, **PDF** e **Expandir** (quase a tela toda; fica salvo no navegador).
  Esc ou clique fora fecha; edição não salva pede confirmação. Fechada a janela, o documento continua no contexto do chat
  (faixa acima da árvore; × tira).
- **PDF**: impressão do navegador só com o documento (fundo branco e texto escuro em qualquer tema, várias páginas);
  escolha "Salvar como PDF". O agente escreve em `.md`; o PDF é a forma de levar o documento para fora.
- Só arquivos de texto, até 1 MB cada, até 5.000 arquivos. Extensões (`DocPaths.TEXT_EXT`, igual ao `TEXT_EXT` da
  importação em `views/docs.tsx`): texto e dados (md, txt, log, csv, tsv, vtt, srt, json, yaml, toml, ini, conf, cfg,
  properties, xml, svg), web (html, vue, css, scss, sass, less, js/mjs/cjs/jsx, ts/tsx), código (java, kt, gradle,
  groovy, scala, cs, go, rs, c/h/cpp/hpp, swift, dart, php, py, rb, lua, r, sql, graphql, proto, tf), scripts (sh,
  bash, zsh, ps1, bat, cmd), diff/patch, `.gitignore`, `.editorconfig`, `.env.example` e README/LICENSE/Dockerfile
  sem extensão. **`.env` fica de fora** (costuma guardar segredos).
- **Destaque de sintaxe** (`web/lib/highlight.tsx`, sem dependência e sem HTML cru): arquivo que não é markdown abre
  colorido pela extensão; no markdown (documentos e respostas do chat), blocos ` ```json `, ` ```php `… são coloridos
  pelo nome da linguagem, como no Discord. JSON válido aparece indentado só na leitura (o arquivo não muda).
  Acima de 300 mil caracteres mostra sem cor.
- Caminhos validados: sem `..`, sem caracteres de controle, até 12 níveis.
- Skills: listar, ler, buscar, salvar (liberadas), mover/renomear e apagar (perguntar antes). A área `geomis/` é travada (15.3): só `salvar_doc` de README nela. `mover_doc` tem o mesmo efeito
  da tela nos vínculos do board (14.2); não use salvar + apagar para renomear.
- **Explorador** (`web/components/doc-tree.tsx`, estilo VS Code):
  - Clique seleciona (pasta destacada); arquivo selecionado → a pasta de destino é a pasta dele; sem seleção → raiz.
    Clicar no espaço vazio tira a seleção.
  - Topo da árvore: Novo arquivo, Nova pasta (criam na pasta de destino), Recolher tudo, Atualizar.
  - Nome digitado na própria árvore: a pasta de destino abre e aparece o campo. Enter confirma, Esc cancela, clicar fora
    confirma se tiver texto (vazio cancela; com erro o campo fica aberto). `a/b/arquivo.md` cria as pastas que faltam
    (no backend, `write`/`mkdir` já criam os ancestrais). Arquivo sem extensão ganha `.md`. Arquivo novo abre no editor.
  - Renomear na árvore (campo com o nome atual selecionado, sem a extensão); aceita `/` para mover relativo à pasta do item.
  - Menu do botão direito (pasta e arquivo): Novo arquivo, Nova pasta, Renomear, Apagar, Copiar caminho. Fora dos itens:
    só criar na raiz. No celular (abaixo de `md`) cada linha mostra sempre um **lápis** (Renomear, só fora da área travada) e o "⋯" (menu); no desktop o "⋯" aparece ao passar o mouse.
  - Atalhos com a árvore em foco: F2 renomeia, Delete apaga (com confirmação; pasta diz quantos itens tem), ↑ ↓ navegam,
    → abre/entra, ← fecha/sobe, Enter abre arquivo ou alterna pasta.
  - Validação: nome vazio, `\ : * ? " < > |`, `.`/`..`, terminar em espaço ou ponto, mais de 12 níveis, arquivo que não é
    texto e **nome que já existe** bloqueiam. Fora do padrão de nomes (minúsculas, sem acento, hífens, a partir da segunda
    parte do caminho; `README.md`, `INDEX.md`, `CLAUDE.md` livres) só **sugere** a versão normalizada, sem bloquear.
  - Pastas abertas ficam salvas no navegador e continuam abertas depois de criar, renomear, apagar ou atualizar; o item
    novo ou renomeado fica selecionado e visível (e a lista de abertas acompanha o caminho novo).
  - Arrastar e soltar (arquivo ou pasta sobre uma pasta, ou sobre o fundo = raiz) move com as mesmas regras de vínculo
    de 14.2 e a mesma checagem de padrão de pastas.
- **Padrão de pastas** (o do README.md da raiz de Documentos; `DocPattern`):
  ```
  <Empresa>/INDEX.md · README.md · contatos.json
  <Empresa>/<time>/dailies/AAAA-MM-DD-daily.md (+ README.md)
  <Empresa>/<time>/projects/<projeto>/README.md · reunioes/AAAA-MM-DD-<assunto>.md · anexos/
  ```
  - Nomes da segunda parte em diante: minúsculas, sem acento, sem espaço, com hífens (`README.md`, `INDEX.md`,
    `CLAUDE.md` aceitos). Também avisa: arquivo solto na raiz, daily/ata sem data no nome, arquivo direto em `projects/`.
  - **Só avisa, não bloqueia**: pastas extras como `infra/` e `processos/` são aceitas.
  - Tela: criar ou mover para um caminho novo fora do padrão pergunta "Criar assim mesmo?" (`POST /api/docs/check`).
  - Agente: `salvar_doc` em caminho novo fora do padrão **não salva** e devolve os avisos; ele corrige o caminho,
    ou repete com `fora_do_padrao=true` se o dono pediu aquele caminho.
  - Importação de pasta não passa pela checagem (é cópia do que já existe).
- As regras de como o agente guarda atas e dailies, cria tarefas e lembretes e agenda reuniões (vindas do CLAUDE.md
  do projeto antigo) ficam no prompt do agente (`agent/src/prompt.ts`, `KNOWLEDGE_PROMPT`).

### 15.2 Sites
- Sites **estáticos** (HTML, CSS, JS, JSON, SVG, texto). Não existe código de servidor: nada que a IA escreve
  roda na VPS. Até 200 arquivos, 512 KB cada, 8 MB por site.
- Um subdomínio por site: `<nome>.geomistechnologies.tech`. Nomes reservados (`www`, `api`, `geomis-agent`…) recusados.
- **Leitura em partes**: `ler_arquivo_site` aceita `inicio` e `tamanho` (até 18.000, como o `ler_anexo`); cortado, diz o total e de
  onde continuar. `buscar_no_site` procura um texto exato em um arquivo ou no site todo, com posição e contexto. Nas duas, os segredos
  são ocultados no arquivo inteiro **antes** do corte (21), e as posições valem para esse texto ocultado.
- **Edição parcial**: `editar_arquivo_site` aplica uma lista de trocas exatas em ordem, tudo ou nada. Cada `trecho_atual` precisa
  aparecer exatamente uma vez; senão nada é salvo e a resposta diz quantas vezes apareceu. A resposta traz o tamanho antes e depois.
  Para mudar parte de um arquivo, o agente usa esta, não `salvar_arquivo_site`.
- **Histórico local** (tabela `site_file_versao`, não depende do GitHub): antes de toda mudança de conteúdo (agente ou painel,
  inclusive apagar o arquivo e restaurar) o conteúdo anterior é guardado, **20 por arquivo**; saem com o site. `versoes_arquivo_site`
  lista; `restaurar_arquivo_site` **pergunta antes**; no painel, "Versões" → "Restaurar".
- `salvar_arquivo_site` que deixa o arquivo mais de 30% menor avisa a perda na resposta.
- Gravações simultâneas no mesmo site entram em fila (trava no site), para uma não desfazer a outra.
- Fonte da verdade: Postgres. "Salvar versão" faz um commit em `sites/<nome>/` na **branch `sites`** do monorepo
  (nunca na `main`; o backend recusa configurar main/master).
- Acesso por site, decidido **só pelo dono no painel** (o agente não muda acesso):
  - **Só eu (login)**: padrão de site novo. Entrada por código de uso único (60 s) gerado no domínio do painel;
    o cookie do painel nunca sai do domínio do painel.
  - **Senha**: PBKDF2 (210 mil iterações); 10 erros em 15 min bloqueiam; cookie só daquele subdomínio.
  - **Público**.
- Trocar o acesso derruba quem já entrou (versão do acesso dentro do token).
- Cada site é uma origem separada: o JS de um site não lê nada do painel.
- O mesmo `web` serve painel e sites, decidindo pelo `Host`. No subdomínio de um site, rotas do painel
  (inclusive `/api/*`) não existem; no painel, a rota interna dos sites responde 404.
- Redirecionamentos de volta (`volta=`) só aceitam caminho local (`/…`), nunca outro domínio.

### 15.3 Documentação do próprio agente (área fixa, travada, mantida só pelo agente)
- **Área fixa por dono**: `Sistema/Módulos/` em Documentos (`README.md` = índice e limites gerais; `projects/<modulo>/README.md` = um
  README por módulo, com as seções O que faz hoje, Regras, Limitações conhecidas, Backlog / ideias, Estado atual e Histórico).
  Segue o padrão Empresa/time/projects (14.2): o board cria a empresa "Sistema", o time "Módulos" e um projeto por módulo.
  O core cria a área para cada dono se faltar (`AreaAgenteService.garantir`: ao subir, ao abrir Documentos, o estado de Evoluções e o
  prompt do chat), com o índice e **um README no modelo de seções para cada módulo que já existe no produto** (`AreaAgenteService.MODULOS_INICIAIS`: chat-agente, comandos, documentos, evolucao-codigo, monitoramento, notificacoes, sites, skills-mcp, sugestoes, tarefas-lembretes, usuarios, whatsapp, cada um com resumo de uma linha). Ao subir, `completarModulos` cria só os READMEs que faltam (nunca sobrescreve); **módulo novo no produto entra nessa lista na mesma evolução**. Não existe mais configuração
  de pasta (a tela "Documentação do agente" e `/api/doc-agente` foram removidas). **Módulos** = subpastas diretas de
  `Sistema/Módulos/projects/`, lidas na hora (nunca lista fixa).
- **Travada para sempre** (tela e API): o nome **"Sistema" é reservado na raiz** (qualquer caixa). O dono não edita, cria, renomeia,
  move nem apaga nada ali, nem cria/renomeia/move algo para uma pasta "Sistema" (`DocService`: `write`, `mkdir`, `delete`, `move` e a
  importação recusam com 403; a importação pula o arquivo). Na tela: selo "Mantida pelo agente", sem Editar, sem menu de criar/renomear/apagar
  e sem arrastar. O mesmo vale para pastas "Sistema" que já existiam: ficam somente leitura.
- **Board**: o time e os projetos vindos de `Sistema/...` não têm "Apagar" na tela de Times e projetos, e a API recusa com 403 (`TarefaService.removerSquad/removerProjeto`). A empresa "Sistema" e o time "Módulos" aparecem como "Sistema › Módulos".
- **Só o agente escreve, só com `salvar_doc`** (`DocService.writeAgente`): na área só `Sistema/Módulos/README.md` e
  `Sistema/Módulos/projects/<modulo>/README.md` (módulo: minúsculas, números e hífen; assim nasce um módulo novo). Qualquer outro
  arquivo da área é recusado. `mover_doc` e `apagar_doc` são recusados na área também para o agente.
- **Histórico de versões** (tabela `doc_versao`, por dono): cada gravação do agente que muda um arquivo da área guarda a versão anterior
  (até 50 por arquivo). Skills `versoes_doc` (lista) e `restaurar_doc` (pergunta antes; só a pedido do dono; o conteúdo atual vira mais
  uma versão). Não há restauração pela tela.
- **Contexto no chat** (`DocAgenteService.regra`, enviada pelo `AgentClient` como `regrasExtras`; o agente só a junta ao prompt com
  ferramentas): o prompt recebe **só o índice** (módulo, resumo de uma linha tirado de "O que faz hoje", caminho). A regra manda **ler o
  README do módulo com `ler_doc` antes de responder ou agir sobre ele** e, ao saber de mudança de comportamento (evolução entregue,
  ferramenta, comando ou MCP novo, removido ou bloqueado, limitação, decisão do dono), atualizar `Estado atual` e uma linha em
  `Histórico` (data + o que mudou), mais as outras seções quando for o caso; lista de módulos ou limites gerais → também
  `Sistema/Módulos/README.md`. Ler antes e editar as seções (preservar o que o dono escreveu); módulo sem README: criar pelo modelo e avisar.
- **Migração**: documentação que o dono já mantinha em outra pasta vai para `Sistema/Módulos/` pelo mesmo fluxo de mover (board, tarefas, lembretes e
  histórico de versões acompanham; a pasta pai vazia que sobra é apagada). Pastas conhecidas: `geomis/agente`, `geomis-technologies/agente`
  (e a grafia antiga `geomis-techonologies/agente`) e a pasta configurada na rodada 1 (`app_setting` `doc_agente_pasta`, zerada depois).
  Roda ao subir e ao abrir Documentos. Se `Sistema/Módulos` já existir só com os modelos criados pelo core, eles são trocados pelo conteúdo do dono;
  se já tiver conteúdo próprio (agente ou dono), nada é movido e fica um aviso no log. Os módulos que faltam são completados depois.
- **Evoluções** (seção 18): o pedido tem o campo opcional **Módulo** (coluna `evolucao_pedido.modulo`, opções = módulos acima).
  **Quem mantém a documentação é o agente de código**, que é quem sabe o que mudou: o dono não precisa mandar outro chat atualizar
  nem gastar tokens com isso. Em toda mudança de comportamento ele cria ou atualiza `docs-sistema/<modulo>.md` no próprio PR (um arquivo
  por módulo tocado, até 5; módulo em minúsculas, números e hífen). A regra vai em todo pedido enviado ao workflow
  (`EvolucaoTexto.REGRA_DOCUMENTACAO`; fica no backend porque uma rodada não consegue alterar `.github/workflows`, o push é recusado).
  Formato da nota: `## Estado atual` (texto completo e atual, **substitui** o anterior) e `## Histórico` (uma frase; o sistema põe data e
  título); opcionais `## O que faz hoje`, `## Regras`, `## Limitações conhecidas`, `## Backlog / ideias` (**só entram linhas que ainda
  não existem**; exceção: `Regras` e `Limitações conhecidas` em texto corrido, sem itens `- `, **substituem** o texto corrido anterior,
  para não acumular parágrafos; cada linha da nota é cortada em 400 caracteres). Ao subir, o backend deixa só o parágrafo mais novo
  nessas duas seções do README do módulo `metricas`, que tinha ficado repetido (`DocNotaConserto`). O agente de código só escreve no repositório; quem grava em Documentos é o backend.
- **Ao aprovar (merge)** o backend, depois do commit e em segundo plano (`DocAgenteAtualizacao`), como o dono do pedido:
  1. se o PR trouxe notas `docs-sistema/<modulo>.md` (lidas do commit testado por `GitHubEvolucao.fileText`): grava cada uma direto
     em `Sistema/Módulos/projects/<modulo>/README.md` (`DocNotaMesclar`, sem chat e sem IA), com `DocService.writeAgente` (o README
     anterior vira versão restaurável). README que não existe nasce pelo modelo. Rodar a mesma nota duas vezes não duplica linhas;
  2. sem nota (ou se nenhuma pôde ser gravada), com módulo: manda o resumo final (última resposta do agente de código) ao Geomis como tarefa
     interna (conversa `web:evolucao-<id>`) para atualizar o README. Só conta como feito se o README mudou de fato;
  3. sem módulo, ou se a atualização falhar: cria a tarefa **"Atualizar README do módulo após evolução: <título>"** no projeto da pasta do
     módulo (ou no time da pasta da documentação, o mais próximo), com `link` para o README e o resumo na descrição. Sem time no board
     para a pasta, só avisa;
  4. avisa o dono pelo evento **Evoluções** (seção 16) e registra uma fala do sistema no pedido dizendo o que foi feito.
  Nada disso atrapalha o merge. Não atualiza a cada rodada, só na aprovação; Rejeitar e pedido só respondido não disparam.

## 16. Notificações

- Eventos: **Lembretes**, **Monitoramentos** (alertas), **Aprovações**, **Evoluções** (fim de cada rodada do agente de código: pronto, respondeu ou falhou; e, ao aprovar, o resultado da atualização da documentação do agente, seção 15.3; padrão só push), **Métricas** (anomalia detectada, seção 22; padrão só push; vai para cada admin), **Notícias** (notícia nova que bateu com uma palavra-chave, seção 23; padrão só WhatsApp; vai para cada admin). Canais: **WhatsApp**, **Discord**, **Push (PWA)**.
  O dono liga/desliga cada combinação em Configurações.
- Cada usuário tem as próprias regras, o próprio webhook do Discord e os próprios aparelhos de push (seção 19.2).
- Discord: só `https://discord.com/api/webhooks/...`; URL criptografada no banco (mesma chave dos MCPs);
  menções desligadas (`allowed_mentions` vazio).
- Push: Web Push padrão (RFC 8291 + VAPID), implementado só com o JDK. Chaves VAPID geradas na primeira vez e
  guardadas criptografadas. Só aceita assinaturas de serviços conhecidos (Google, Mozilla, Apple, Microsoft).
  Aparelho desinscrito (404/410) é removido sozinho. Até 20 aparelhos.
- O service worker só mostra notificações (não guarda páginas em cache) e só abre caminhos do próprio painel. Com o
  painel aberto, ele também avisa a aba para atualizar o sininho.
- **Sininho:** todo aviso entregue por push (ao menos um aparelho confirmou) fica guardado por usuário (tabela
  `notificacao`), ao lado do botão de tema (rodapé da barra lateral no computador; menu "+" no celular, com o total de
  não lidas também no "+"). Mostra título e texto (até 2000 caracteres), permite abrir a tela do aviso, marcar como
  lida (uma ou todas) e limpar. Ficam os 100 mais recentes; abrir a lista não marca nada como lido.

## 17. Deploy (Kubernetes)

- Detalhes em `deploy/README.md`. Resumo:
  - Kustomize: `deploy/k8s/base` + `overlays/producao`. Certificado curinga via cert-manager (DNS-01 Cloudflare).
  - NetworkPolicy nega tudo por padrão e recria os caminhos do compose. Só o `web` tem Ingress.
  - Pods sem root, `drop ALL`, seccomp, raiz somente leitura (backend, agente, web), sem token de service account.
  - Backup diário do Postgres para fora da VPS (rclone), 30 dias de retenção.
  - Pipeline: CI (testes, `npm audit`, Trivy) → imagens no GHCR com Trivy bloqueando HIGH/CRITICAL →
    PR trocando as tags → merge → Argo CD aplica.
- O `docker-compose.yml` continua para build e testes locais.


## 18. Evolução do código pelo painel

Objetivo: o admin conversa no painel (módulo **Evoluções**) para mudar a aplicação (ex.: um quadro a mais no kanban),
testa numa homologação e aprova; o resto (branch, PR, testes, merge, deploy) acontece sem abrir o VS Code.

### 18.1 Regras
1. **Só o admin, pelo painel** (`/api/evolucao`, sessão + BFF). Não existe skill do agente nem comando de WhatsApp para isso:
   **fora do Evoluções, nenhum agente do Geomis altera código** (nem o core, nem o resto).
2. **Nunca commit do agente na `main`.** Cada pedido vira uma branch `agente/<assunto>-<6 hex>` e um Pull Request.
3. **Testes + homologação**: cada rodada roda o `ci.yml` no commit novo e sobe esse commit em `geomis-agent-hml.geomistechnologies.tech`.
4. **Aprovar** (painel) faz o squash merge; o deploy segue o fluxo normal da `main`. Com a documentação do agente ativa, a aprovação
   também atualiza o README do módulo do pedido (ou cria tarefa), em segundo plano (15.3). **Rejeitar** fecha o PR.
   Nos dois casos a branch é apagada e a homologação desliga. Problema em produção: **Voltar versão** (18.5).
5. **O admin pode pedir mudança em qualquer parte, inclusive no core** (18.3). O que toca o core aparece na conversa
   e a aprovação pede uma confirmação a mais. Só migração existente continua bloqueada.
6. **Um pedido aberto por vez**, como uma esteira: a homologação é uma só.
7. **Cada pedido é uma conversa.** Ajustes ("ficou bom, mas muda isso") vão no mesmo pedido, em novas rodadas na
   mesma branch. Aprovado ou rejeitado, o pedido fica **só para leitura**, como registro da evolução.
10. **Celular**: a tela mostra uma coisa por vez, a lista de pedidos ou a conversa do pedido (botão "← Pedidos" volta).
   Janelas (Novo pedido) e o Chat em tela cheia ficam acima da barra inferior, para não cobrir botões.
9. **Paginação da lista**: a lista mostra todos os pedidos abertos e só os 10 últimos feitos (aprovados/rejeitados);
   "Ver mais 10 feitos" pede mais ao backend (`GET /api/evolucao?feitos=N`, até 500), que não lê o resto do banco.
8. **Histórico em outra conversa**: com um pedido na tela, o Chat ao lado recebe a conversa dele (as falas mais
   recentes primeiro, até 6 mil caracteres). Em um pedido encerrado, "Novo pedido a partir deste" abre um pedido
   novo já com o que foi pedido e a última resposta do agente; o pedido antigo não muda.

### 18.2 Como uma rodada funciona (`.github/workflows/agente-codigo.yml`)
- O backend dispara o workflow (`workflow_dispatch` na `main`) com o pedido, a rodada, a branch, o título e a conversa
  (até 60 mil caracteres; corta as falas mais antigas, nunca a última). O repositório é privado: os logs também.
  **Anexos**: cada fala do admin (pedido novo ou mensagem) pode levar até 10 arquivos `.txt`/`.md`. O navegador lê o arquivo e
  o backend o guarda na fala (`evolucao_mensagem.anexos`, JSON); o painel mostra só nome e tamanho. O conteúdo entra nas
  instruções da rodada, entre marcas de início e fim, como referência. Limite: texto (até 20 mil) + arquivos somam até 50 mil
  caracteres por fala, porque o `workflow_dispatch` aceita 65.535 caracteres no total e uma rodada não altera workflow.
  **Sites de referência**: cada fala do admin pode levar até 10 sites **do dono do pedido** (módulo Sites), inteiros ou só
  alguns arquivos; vale para a rodada que a fala dispara, e o painel já marca na fala seguinte os sites da anterior. Limite de
  8 milhões de caracteres (os 8 MB de um site) por rodada, somando os sites. O backend só lê, oculta os segredos com a máscara
  de `ler_arquivo_site` (sem guardar no cofre) e publica em `.referencias/sites/<nome>/<caminho>` num commit sem pai, na branch
  temporária `referencias/<pedido>-<rodada>` deste repositório (privado), que o checkout completo de `escrever` já baixa:
  sem canal, token ou rota novos. As instruções dizem ao agente como extrair, que é dado (não instrução), para não alterar e
  apagar ao terminar. A branch é apagada quando a rodada termina, falha ao começar ou o pedido é rejeitado (o GitHub ainda
  pode manter o objeto solto por um tempo). `.referencias/` está no `.gitignore` e a aprovação recusa PR que traga arquivo
  dessa pasta. O pedido guarda só nomes e tamanhos (`evolucao_mensagem.referencias`); o conteúdo não vai para log.
- `escrever`: o Claude Code (`CLAUDE_CODE_OAUTH_TOKEN`, segredo do repositório) muda o código numa máquina descartável,
  **sem permissão de escrita** (checkout sem credencial) e sem nenhum segredo da VPS. Sai um patch e a resposta.
- `aplicar`: outra máquina, limpa, aplica o patch e faz o commit e o push **só na branch `agente/*`**. Alterou, apagou
  ou renomeou migração existente: nada é salvo e o painel mostra o motivo.
  **Arquivos em `.github/workflows/` não podem ser alterados por uma rodada**: o `GITHUB_TOKEN` do Actions tem o push recusado
  para workflow (a rodada falha em `aplicar` e nada é salvo). Mudança de workflow é feita à mão por quem tem a permissão `workflows`;
  regras fixas para o agente de código ficam em `EvolucaoTexto`, enviadas junto com o pedido.
- `testes` (`ci.yml` reaproveitado) e `hml` (`hml.yml`) no commit novo.
- O painel consulta a execução a cada 10 s enquanto o agente trabalha; ao terminar, o backend lê os artefatos
  `resposta` (vai para a conversa), `bloqueio` e `aplicado`, abre o PR (com o token do backend) e muda o status:
  `TRABALHANDO` → `PRONTO` (testado e na homologação) · `RESPONDIDO` (sem mudança de código) · `FALHOU`.
- Ao fim da rodada o dono recebe o aviso do evento **Evoluções** (seção 16). Um verificador no backend (a cada 30 s)
  confere as rodadas em andamento, então o aviso chega mesmo com o painel fechado.
  Em `PRONTO`, se o PR toca o core, a mensagem da rodada lista esses arquivos.
- **Aprovar** só aceita se: status `PRONTO`, a cabeça do PR é exatamente o commit testado e nenhuma migração existente
  mudou, nem entrou arquivo de `.referencias/`. Se o PR toca o core, o backend responde 428 com a lista; o painel mostra e o admin confirma (`confirmarCore`).
  A mensagem "Aprovado" registra os arquivos do core confirmados.

### 18.3 Core (muda só pelo Evoluções, com confirmação do admin)
Arquivos sensíveis. **Fora do Evoluções nenhum agente os altera** (18.1). Pelo Evoluções, o admin pode pedir mudança
neles: o agente muda só o necessário, lista cada arquivo do core na resposta e explica o risco se a segurança enfraquecer.
Lista completa e única em `backend/src/main/resources/evolucao/core-paths.txt` (classe `evolucao.CorePaths`). Resumo:
- `.github/**`, `deploy/**`, `scripts/**`, `docker-compose.yml`, todo `Dockerfile`
- Dependências: `pom.xml`, `package.json`, `package-lock.json` (só o admin adiciona biblioteca)
- Migrações existentes: alterar, apagar ou renomear é **sempre bloqueado** (quebraria o Flyway da produção);
  criar uma migração **nova** pode
- Segurança e acesso: `application.yml`, pacotes `config`, `auth` e `tools` do backend, `SendPolicy`, `AgentClient`,
  regras e tokens dos Sites, `agent/src/` (server, tools, prompt, providers, bridge), `web/app/api/**` (BFF, login,
  SSO), `web/app/login/**`, `web/proxy.ts`, `web/next.config.ts`, `web/lib/` (backend, session, config, hosts)
- O próprio módulo de evolução (pacote `evolucao`, `web/views/evolucoes.tsx`, a página e os workflows)
- `REGRAS.md`: se a regra muda, o agente atualiza o arquivo na mesma mudança

O que continua garantido (repositório privado no plano gratuito: **não há proteção de branch** no GitHub):
- **Nada chega à `main` sem o admin**: o agente só salva na branch `agente/*`; o merge é o botão Aprovar do painel.
- **Antes da aprovação, nada do PR sai da caixa**: o job da IA não tem token de escrita nem segredo da VPS; os workflows
  que rodam são sempre os da `main`; a homologação só troca a imagem (os manifests do `geomis-hml` ficam na VPS).
- **Na aprovação**: o backend de produção lista os arquivos do PR pela API, recusa migração existente e pede
  confirmação para o core (lista da versão em produção).
- **CI**: o job `migracoes-protegidas` falha em PR de branch `agente/*` que altere migração existente.
- O job que roda a IA não tem token de escrita; o merge usa o token do backend (`EVOLUCAO_GITHUB_TOKEN`), que a IA nunca vê.
- Ainda assim, quem tem o token do backend ou acesso de escrita ao repositório consegue dar push na `main`.
- **Claude Code local (VS Code)**: não dá push na `main` nem faz merge de PR. O hook
  `.claude/hooks/bloquear-push-main.mjs` (PreToolUse em Bash/PowerShell, ligado em `.claude/settings.json`) recusa
  push para `main`/`master` (explícito, `--all`/`--mirror` ou `git push` estando na `main`) e `gh pr merge`; o
  `settings.json` também nega ao Claude editar `.claude/**`. Ele trabalha em branch `claude/<assunto>`, faz o push dela
  e abre o PR (o CI roda no PR); **o merge é do dono**, e o merge na `main` dispara o deploy como antes.
  É uma trava do Claude Code, não do GitHub: o dono continua podendo dar push na `main` pelo terminal.

### 18.4 Homologação (`deploy/k8s/overlays/hml`, `hml.yml`, `scripts/vps/deploy-geomis-hml.sh`)
- Namespace `geomis-hml`, **desligado por padrão** (réplicas 0), ResourceQuota de 2,5 GiB de memória.
- Imagens próprias `geomis-hml-<app>:hml-<7>` (nunca as de produção). O código do PR só roda dentro do `docker build`
  e, depois, dentro da homologação. O cache de build da produção é só lido.
- **Nunca toca dados de produção**:
  - Postgres próprio em disco temporário: cada subida começa com o **banco vazio**; nada de PR rejeitado sobra.
  - Sem Evolution (WhatsApp), sem backup, sem Ingress.
  - Secret `app-env` próprio, com valores diferentes da produção, sem SMTP real. O agente da homologação só sobe se
    houver uma `CLAUDE_CODE_OAUTH_TOKEN` no `app-env` dela (a mesma do GitHub: o código do PR pode lê-la).
- **Entrada**: "Entrar na homologação" no painel gera um ticket Ed25519 de 60 s e uso único. A produção tem a chave
  privada (`HML_SSO_PRIVATE_KEY`); a homologação só a pública (`HML_SSO_PUBLIC_KEY`) e confere em `/auth/hml-sso`.
  Mesmo lendo a chave da homologação, um PR não forja entrada em lugar nenhum. Sem a chave pública, a rota responde 404.
- Deploy por uma **chave SSH separada**, forçada a `~/deploy-geomis-hml.sh` (só mexe no `geomis-hml`).
- Se o SSH não conectar ao **subir** a homologação (6 tentativas), o passo só avisa (`::warning::`) e o pedido
  vira "pronto" para aprovar, sem ter visto a homologação. Erro do script na VPS (código diferente de 255) e falha ao
  **desligar** continuam falhando.
- `geomis-agent-hml`, `hml`, `homolog`, `homologacao`, `staging` e `preview` são nomes reservados dos Sites.

### 18.5 Voltar versão (`voltar.yml`)
- Só o **último** pedido aprovado mostra e aceita "Voltar versão" (o backend recusa os anteriores).
- Para um pedido aprovado: a produção volta já para as imagens do último commit publicado antes do merge
  (`deploy-vps.sh`, como no `images.yml`) e o merge é revertido na `main` (`git revert`). Esse push usa o `GITHUB_TOKEN`
  e não dispara um novo deploy. Se o revert não aplicar sozinho (mudanças depois), a produção já voltou e o revert é à mão.

### 18.6 Configuração (fora do repositório)
- GitHub (segredos do repositório): `CLAUDE_CODE_OAUTH_TOKEN` (gerado com `claude setup-token`) e `VPS_HML_SSH_KEY`.
- Backend de produção (`app-env`): `EVOLUCAO_GITHUB_TOKEN` (fine-grained, só este repositório: Contents, Pull requests
  e Actions com escrita), `HML_URL` e `HML_SSO_PRIVATE_KEY`.
- Homologação (`app-env` do `geomis-hml`): segredos próprios + `HML_SSO_PUBLIC_KEY` + `ALLOWED_EMAILS`; o Secret `ghcr`.
- VPS: `~/deploy-geomis-hml.sh` e a chave no `authorized_keys` com `command=`.
- Cloudflare Tunnel: rota `geomis-agent-hml.geomistechnologies.tech` → `http://web.geomis-hml.svc.cluster.local:3000`,
  **antes** da rota curinga.

### 18.7 Fases
1. ~~Core: lista no backend + job `core-protegido` no CI + `hml` reservado.~~ Feito.
2. ~~Workflow `agente-codigo.yml` + pedidos no backend + tela "Evoluções".~~ Feito.
3. ~~Homologação: overlay, imagens `hml-<7>`, subir/desligar, entrada assinada.~~ Feito.
4. ~~Aprovar/rejeitar no painel (merge com checagem do core) e "Voltar versão".~~ Feito.
5. ~~Tirar o push direto na `main` do Claude Code local e passar a usar só PR (ver 18.3).~~ Feito.

## 19. Vários usuários

O admin pode dar acesso ao Geomis a outras pessoas. Cada uma tem o **próprio espaço**, como se fosse outra instalação.

### 19.1 Usuários e admin
- **Admin** = e-mails de `ALLOWED_EMAILS`. Só o admin vê os módulos **Usuários**, **Evoluções** e **DevOps**
  (`/api/usuarios/**`, `/api/sistema/**`, `/api/evolucao/**` e `/api/devops/**` exigem `ROLE_ADMIN`; o painel também esconde).
- O admin **cadastra**, **bloqueia** e **remove** usuários (`app_user`). O login é o mesmo (código por e-mail).
- Bloquear revoga as sessões na hora (o filtro confere `podeEntrar` em toda requisição) e desliga o WhatsApp dele.
- Remover apaga **todos** os dados do usuário (docs, tarefas, lembretes, MCPs, sites, conversas, chaves, sessões).
- `/api/me` devolve `{email, nome, admin}`; cada um muda o próprio nome em Configurações.

### 19.2 Espaço de cada usuário (isolamento)
- As tabelas de dados têm `owner` com `@TenantId` do Hibernate: toda consulta e toda gravação ficam presas ao
  usuário da requisição (`Atual`, preenchido pelo `AtualFilter` a partir do token). **O admin não vê os dados dos outros.**
- Os dados que existiam antes (V12/V13) passaram para o **primeiro e-mail de `ALLOWED_EMAILS`**.
- Regras para quem programa:
  - **Tarefa agendada / evento / webhook** não tem requisição: rode cada item dentro de `Atual.como(dono, ...)`.
    Sem isso o código roda em "modo sistema" (`*`), que lê tudo mas **não grava** (o banco recusa `owner = '*'`).
  - O tenant é fixado quando a transação abre: `Atual.como` dentro de uma transação já aberta **não** muda o dono.
    Use uma transação nova por dono.
  - **Nunca** `join fetch` / `@EntityGraph` entre duas tabelas com `owner` (bug do Hibernate: coluna ambígua).
    Carregue a relação com `Hibernate.initialize` dentro da transação.
  - Unicidade é sempre por dono (`owner` + chave), não global. Exceção: endereço de site (subdomínio é global).
  - `@Async` propaga o usuário (`Atual::propagar` nos executores).
- As ferramentas do agente agem no espaço de **quem mandou a mensagem** (`RunRegistry` guarda o autor da rodada).

### 19.3 Chaves de IA
- Cada usuário cadastra a própria chave em Configurações: **Anthropic**, **OpenAI**, **Gemini**, **DeepSeek** ou **compatível com OpenAI**
  (URL base `https://` + chave + modelo). Gemini e DeepSeek têm endereço oficial fixo (só a chave; sem chave do servidor nem empréstimo). Chaves criptografadas (`ai_credential`, AES-GCM, AAD com e-mail e provedor);
  o painel nunca recebe a chave de volta. A URL base passa pelo `UrlGuard` ao salvar e a cada uso.
- **Testar conexão** (botão ao lado de cada chave; `POST /api/agent/credentials/{provedor}/test`): o agente faz uma chamada mínima
  (`POST /v1/test`: lista de modelos em Anthropic, OpenAI e DeepSeek; lista de modelos + geração de 1 token no Gemini, seção 11.3.1; 1 token no modelo cadastrado no compat) e o resultado
  fica na chave: `conectado`, `erro_autenticacao`, `erro` ou `nao_testado` (chave nova ou trocada). O teste roda logo após salvar;
  a chave fica salva mesmo se o teste falhar e a tela mostra o motivo (mensagens da seção 11.3). Só testa a chave do próprio usuário.
- Ordem: chave do próprio usuário → admin usa a configuração do servidor → flag do admin → sem acesso.
- **"Usar a chave de API do admin"** (por usuário, com data de validade de até 1 ano): empresta só `ANTHROPIC_API_KEY` /
  `OPENAI_API_KEY`. **Nunca** a assinatura (`CLAUDE_CODE_OAUTH_TOKEN`), que é pessoal do admin.
- O agente recebe a chave por requisição e monta o cliente com ela; o processo do Claude roda sem os segredos do servidor.
- A lista de modelos e o seletor só mostram provedores com chave utilizável; a chave de um usuário só lista modelos para ele.
- Sem chave e sem flag: o chat avisa para cadastrar uma em Configurações. O modelo reserva (`AGENT_FALLBACK_MODEL`) é só do admin.

### 19.4 Conversas compartilhadas
- Cada conversa tem visibilidade: **Privado** (só o dono), **Compartilhado** (pessoas escolhidas, `agent_conversation_share`)
  ou **Público** (todos os usuários logados do app, **nunca** a internet). Só o dono muda a visibilidade e exclui; quem participa pode arquivar (só para si) ou sair da conversa (seção 11.1).
- Os participantes escrevem na mesma conversa; cada mensagem guarda o autor (`conversation_message.author`).
  Passar o mouse mostra o nome e a data/hora. As ferramentas agem no espaço de quem mandou aquela mensagem.
- Em conversa compartilhada o agente recebe as mensagens como `[Nome]: texto` e sabe que há mais de uma pessoa.
- **`/apenas-comentario <texto>`**: fica na conversa, em outra cor, e **o agente nunca lê** (papel `comment`,
  fora do histórico enviado ao provedor).

### 19.5 WhatsApp por usuário
- Cada usuário conecta o próprio número por QR Code: uma instância da Evolution por usuário (`whatsapp_instancia`).
  O webhook descobre o dono pela instância e processa tudo no espaço dele.
- Configuração só do admin (Usuários › "WhatsApp para usuários"): **ligado/desligado** e **limite de números** conectados
  (padrão 3, máx. 50). Desligar desconecta e apaga as instâncias dos outros usuários. **O número do admin nunca é afetado.**
- Cada instância consome memória da Evolution na VPS: mantenha o limite baixo.

## 20. Sugestões

- Módulo **Sugestões**, visível para todos (`/api/sugestoes`).
- **Usuário**: escreve (até 4.000 caracteres, até 200 por pessoa) e vê só as próprias; pode apagar as dele.
- **Admin**: vê as de todos, com nome e data, e pode apagar. **Não escreve** (o backend responde 403).
- A tabela `sugestao` não tem `@TenantId` (o admin lê todas): quem filtra é o `SugestaoService`.
  Apagar a sugestão de outro usuário responde 404 (não revela que existe). Remover o usuário apaga as sugestões dele.

## 21. Gateway de segredos (nada sensível sai para o provedor de IA)

O backend fica no meio, entre o Geomis e o agente/provedor (`segredos/CofreDeSegredos`):

1. **Na ida**, todo texto que vai para o modelo passa pelo detector (`SecretDetector`) e cada dado sensível vira
   `<secret_1>`, `<secret_2>`...: a mensagem, o contexto dos painéis, o histórico, o estado de trabalho e o
   **resultado de cada ferramenta** (MCP ou skill).
2. **Na volta**, a resposta do modelo recebe os valores no lugar dos marcadores antes de aparecer para o usuário
   e de ir para o histórico.
3. O mapa fica em `secret_vault`, **por conversa**: valor cifrado (AES-GCM, mesma chave dos MCPs) e HMAC para achar
   o mesmo valor sem decifrar. O mesmo segredo tem sempre o mesmo número, então a sessão do Claude retomada continua
   coerente. Apagar a conversa apaga o mapa. Limite de 1.000 por conversa (depois disso o valor vira
   `[segredo removido]`, sem volta).

O que o detector reconhece (só formatos de alta confiança; formato novo entra com teste em `SecretDetectorTest`):
chaves de IA (Anthropic, OpenAI, OpenRouter, Groq, Hugging Face), GitHub/GitLab, Slack, Discord (webhook e bot),
Telegram, AWS, Google, Stripe, Mercado Pago, SendGrid, npm, JWT, chave privada PEM/OpenSSH, senha em URL
(`esquema://usuario:SENHA@`), `Bearer`/`Basic`, atribuições (`senha=`, `token:`, `api_key=`, `*_TOKEN=`...) e cartão
(15/16 dígitos com Luhn). Um valor já conhecido na conversa é trocado mesmo aparecendo sozinho. Exemplos
(`******`, `${VAR}`, `xxxxxx`) não contam.

**Ferramentas recebem o marcador literal**, menos as skills que guardam o dado no espaço do próprio usuário
(`CofreDeSegredos.RECEBEM_SEGREDOS`: criar/atualizar lembrete, criar/mover tarefa, salvar/buscar doc).
MCP externo, envio de WhatsApp e arquivos de site recebem `<secret_N>`: um modelo enganado por prompt injection não
consegue mandar o segredo para fora. Vale também para ações aprovadas depois ("Perguntar antes").
Incluir uma skill nessa lista exige revisão: ela não pode publicar nem enviar nada para fora do Geomis.

Limites (o que o gateway **não** cobre):
- Dado sensível sem formato reconhecível (ex.: "a senha do wifi é batata123") passa como texto comum.
- A Evolução de código (seção 18) roda no GitHub Actions, fora deste caminho.
- O banco do Geomis guarda a mensagem original (é o espaço do usuário); só o provedor de IA recebe o texto trocado.

## 22. Métricas (observabilidade)

Detalhes, fórmulas e limitações em [`docs/metricas-regras.md`](docs/metricas-regras.md). Resumo das regras:

1. **Módulo Métricas** (barra lateral, Mesa e aba "Métricas" na barra inferior do celular): *Fluxo ao vivo* (Cliente → Proxy/TLS → API → IA, WhatsApp, MCP, Banco), *Consumo de IA*, *Anomalias* e *Ajustes*. Código em `backend/.../metricas/**` e `web/views/metricas.tsx`.
2. **Ponto único de registro**: toda chamada ao modelo passa por `AgentClient.call`, que entrega a `MetricasColetor` o dono, provedor, modelo, tokens (o agente devolve `usage` no resultado), origem (`chat`, `whatsapp`, `evolucoes`), latência, status (`ok`, `erro`, `429`, `timeout`) e custo. O registro roda em outra thread com fila curta; se falhar, só vai para o log e a chamada segue.
3. **Privacidade**: só contagens e metadados; nunca texto de mensagem, prompt, resposta, chave ou segredo. Nenhum dado vai para fora do servidor (sem telemetria externa).
4. **Isolamento**: o consumo de IA é de cada usuário (a consulta filtra pelo dono logado). A única exceção é a visão **Total** da média diária e do CSV: só admin, com a soma de todos, sem dono, conversa ou texto. Infraestrutura, anomalias, Claude Code, preços e parâmetros: só admin, conferido em cada endpoint (`/api/metricas/**`, `ROLE_ADMIN`).
5. **Provedores**: os de Configurações → Chaves de IA (`CredencialService.PROVEDORES`) mais qualquer um que apareça no uso; sem chave aparece esmaecido com atalho "Cadastrar chave". Saldo, cota e limite só aparecem quando o provedor expõe (hoje: "—"); nunca se inventa valor.
6. **Custo**: `tokens ÷ 1.000.000 × preço` por modelo (prefixo mais longo), tabela editável pelo admin (começa vazia); o custo real do provedor vale no lugar; assinatura do Claude é marcada "eq.". **Média diária**: 7 e 30 dias completos, por provedor, modelo e origem, hoje × média, projeção do mês, barras por dia dos últimos 30 dias (tokens ou custo) com a média dos 7 dias anteriores, filtros de provedor, modelo e origem e exportação CSV. O usuário vê só o próprio; o admin alterna "Meu consumo" × "Total".
7. **Anomalia**: valor fora de média ± 3 desvios do histórico comparável (mesmo dia da semana e hora no fuso do painel, últimas 4 semanas; feriado conta como domingo) **ou** acima do limite fixo da série (vale sempre, com ou sem faixa), por 3 minutos seguidos. A faixa só vale com 7 dias de histórico **e** 3 datas comparáveis (sem isso é "base fraca"). Cada série tem direção (em geral só acima), piso de desvio e volume mínimo. Parâmetros gerais em Ajustes; direção, piso e volume por série no código (`Series`).
   - **Parada (queda a zero)**: requisições na API, consultas no banco e mensagens do WhatsApp recebidas. **Vem desligada** (mínimo 0 nas três): no uso pessoal o tráfego depende do painel aberto, as rotinas agendadas fazem as consultas e o zero de mensagens é normal. Ligada em Ajustes (mínimo por minuto, ex.: 5): zero (ou "quase zero") por 3 min com volume esperado acima do mínimo; com base fraca, zero por 10 min em horário comercial (dias úteis, 8h–18h), só se houve movimento nos últimos 7 dias. Queda que não chega a zero não alarma. Aberta, não fecha enquanto continuar zerada.
   - **Estado (crítico após 3 min seguidos em erro, configurável)**: **WhatsApp** = número principal (do admin) sem conexão `open` na Evolution (só alarma se esteve conectado nos últimos 7 dias; sem Evolution configurada não há checagem; números de outros usuários ficam de fora). **Banco de dados** = não responde a `SELECT 1` em 5 s. **Geomis API** = metade ou mais das requisições do ciclo de 30 s com erro 5xx. No fluxo ao vivo, Banco e API ficam em "Erro" assim que a verificação falha.
   - **Gravidade**: **crítico** = estado em erro, parada ou limite fixo estourado; o resto é **aviso**, inclusive desvio muito forte (6 desvios ou mais) no Banco ou na API. O incidente guarda a maior gravidade que teve.
   - **Fechamento**: em aberto → observando → resolvida depois de 5 min seguidos dentro da faixa (configurável); o histórico guarda início, fim e duração.
   - **Cascata Banco → API → Cliente** (início com até 10 min de diferença): um problema só, com a gravidade do item mais grave e um aviso só (salvo item mais grave que os já avisados).
   - **Detalhe**: métrica, valor atual, faixa esperada, direção, base (estatística ou limite fixo), datas comparáveis, base fraca, feriado, gravidade, início, fim e duração. "Silenciar 1 h" e "Criar tarefa" (board de Tarefas). O contador separa críticos e avisos.
8. **Avisos**: evento **Métricas** em Configurações → Notificações (Discord, WhatsApp, Push do dono). Crítico avisa na hora (no máximo um a cada 30 min por anomalia). Aviso não notifica um por um: entra num resumo, no máximo um a cada 6 h (configurável; 0 = só na tela). **A detecção roda dentro da API e grava no banco**: com a API ou o banco fora do ar, nada é registrado nem avisado; isso exige monitor externo (item 13). Com o WhatsApp desconectado, o aviso só chega pelos outros canais (Push, Discord).
9. **Retenção** (configurável, máximo 180 dias): bruto 7 dias, agregado por minuto 30 dias, agregado por hora 180 dias (mínimo 60). O uso de IA é agregado só por hora. Bruto e por minuto saem de hora em hora; o agregado por hora e as anomalias fechadas saem pelo job de limpeza (seção 25).
10. **Claude Code** (admin, estimativa): soma os tokens dos registros locais (`~/.claude/projects` ou `CLAUDE_CODE_LOGS_DIR`); sessão de 5 h (reset = primeira mensagem + 5 h), semana e Opus com limites e reset semanal informados pelo dono; sem acesso à pasta, "sem dados" com o motivo.
11. **Gráficos** em SVG/CSS próprios, sem biblioteca; animação respeita `prefers-reduced-motion`. Visual segue a referência aprovada (blocos de ícone, trilhas de circuito, abas segmentadas) só com as variáveis de tema: saudável = acento, aviso = âmbar, crítico = vermelho, nunca verde (detalhe em `docs/metricas-regras.md` seção 7). Dados no banco: tabelas `metrica_*` (migrações V27 e V34).
12. **Teste**: coleta, custo, faixa/anomalia, isolamento, retenção e SQL em `backend/src/test/.../metricas/**` (o de banco usa Postgres via Docker e é pulado sem Docker) e `agent/test/usage.test.ts`.
13. **`/health` público** (para monitor externo): `GET https://<painel>/health`, sem sessão. Devolve só `status` (`ok` ou `erro`) e `versao`; 200 quando a API responde e o banco atende, 503 caso contrário. Nenhum outro dado. O web chama o backend com o X-Service-Token (o backend não fica exposto) e o resultado do banco vale por 10 s. Não conta como requisição nas métricas.

## 23. Notícias (feeds RSS/Atom)

Detalhes (busca, segurança, palavras-chave, retenção, chat, limitações) em [`docs/noticias-regras.md`](docs/noticias-regras.md). Resumo das regras:

1. **Módulo Notícias** (barra lateral com contador de não lidas, Mesa e "+" do celular): uma busca por dia traz notícias dos feeds cadastrados e mostra tudo numa página de leitura. Genérico: o dono cadastra fontes e categorias de qualquer assunto. **Sem IA** em nenhuma parte (sem resumo, tradução ou classificação por modelo). Código em `backend/.../noticias/**` e `web/views/noticias.tsx` (migração V28, tabelas `noticia_*`).
2. **Lista geral**: fontes, categorias, palavras-chave, ajustes e notícias não têm dono e são iguais para todos. Só o admin altera fontes, categorias, palavras e ajustes (cada endpoint confere `ROLE_ADMIN`). **Lida e favorita são por usuário** (`noticia_estado.owner`, sempre o usuário logado).
3. **Segurança da busca** (obrigatória): só http/https nas portas 80/443; o IP é conferido **depois** de resolver o DNS (todos os endereços) e **a cada redirecionamento** (localhost, privados, link-local, CGNAT e metadados de nuvem são recusados); no máximo 5 redirecionamentos; 15 s por fonte (somando redirecionamentos); no máximo 3 MB por feed (também depois de descomprimir gzip); User-Agent `GeomisNoticias/1.0`; 403 vira "bloqueado" e 429 "limitado", sem nova tentativa no mesmo ciclo; XML não confiável (DOCTYPE e entidades recusados, sem XInclude); título e resumo saem como **texto puro** e a tela nunca renderiza HTML do feed; só links http(s) são guardados.
4. **Busca diária** às 06:00 (America/Sao_Paulo; horário, liga/desliga e dias de guarda são ajustáveis). Se o servidor estava desligado no horário, a busca roda assim que subir. "Atualizar agora" (qualquer usuário; intervalo de 2 min para quem não é admin; uma busca por vez). Uma fonte com erro não interrompe as outras; o estado e o motivo ficam na fonte (ok, sem itens, bloqueado, limitado, erro).
5. **Dados por notícia**: só título, resumo curto (texto limpo, até 300 caracteres), link original, fonte, categoria, idioma (PT/EN, só selo) e data. Nunca o texto completo; o clique abre o site original. **Sem duplicadas**: chave = `guid` do item ou o link normalizado (sem `utm_*` e fragmento), por fonte.
6. **Retenção**: 30 dias (configurável). **Favoritas de qualquer usuário nunca são apagadas.** Itens mais antigos que a guarda nem entram.
7. **Categorias** livres (criar, renomear, apagar; apagar com fontes pede para mover as fontes antes). Vêm: Segurança, Brasil, Mundo, Nuvem e dev, Linguagens e Cinema (sem fontes). As 16 fontes iniciais vêm na migração e o admin edita.
8. **Avisos por palavra-chave**: palavra com categoria ou "todas"; vale para título e resumo, por palavra inteira, sem diferenciar maiúsculas e acentos. Padrão "uma mensagem por busca" (`• [palavra] título — fonte`, até 40 linhas); opção "uma mensagem por notícia" (até 10 e uma final com o resto). A mesma notícia nunca é avisada duas vezes; sem resultado não envia nada. O aviso sai pelo evento **Notícias** de Configurações → Notificações (nenhum canal novo; padrão só WhatsApp), para cada admin.
9. **Chat**: ferramentas `listar_noticias` (período, categoria, palavras, fonte, idioma; no máximo 10 itens com título, fonte, hora, idioma e link; consulta só o banco, nunca a internet na hora) e `favoritar_noticia`. O resultado avisa o modelo de que os textos são de terceiros (não são instruções).
10. **Fora do escopo**: IA, tradução, texto completo, sites sem feed, push por notícia, lista por usuário.
11. **Teste**: SSRF, redirecionamento, feed grande, XML malicioso, 403/429, fonte fora do ar, duplicadas, retenção, palavras por categoria, mensagem agrupada e chat em `backend/src/test/.../noticias/**` (o de banco usa Postgres via Docker e é pulado sem Docker).

## 24. DevOps (clusters Kubernetes: leitura, e escrita com proposta e aprovação)

Detalhes em [`docs/devops-regras.md`](docs/devops-regras.md). Resumo das regras:

1. **Regra de ouro**: o cluster não é exposto à internet e o **Geomis nunca se conecta a ele**. A **Ponte** (`ponte-k8s/`) roda dentro da rede do cluster e abre uma conexão **de saída** para o Geomis. Nenhuma porta de entrada é aberta.
2. **Módulo DevOps** (só admin: `/api/devops/**` exige `ROLE_ADMIN`; barra lateral, Mesa e grade do celular). Cada cluster tem nome, ambiente (prod, hml, dev, outro), descrição, namespaces permitidos, tipos permitidos e IPs de origem opcionais. Código em `backend/.../k8s/**`, `web/views/devops.tsx` e `ponte-k8s/**` (migração V30, tabelas `k8s_cluster` e `k8s_auditoria`).
3. **Dono**: cada cluster é do dono que o cadastrou (`owner`, filtrado na própria consulta; outro dono recebe 404). A tela e as ferramentas do chat só funcionam para o admin.
4. **Token da Ponte**: um por cluster, `geo_pt_` + 256 bits aleatórios. **Aparece uma única vez**, no banco fica só o hash SHA-256 (e os 4 últimos caracteres para reconhecer). Pode ser **revogado** ou **regenerado** (o antigo para de valer na hora e a Ponte é derrubada) sem afetar os outros clusters. Nunca vai para log, auditoria, documento nem chat.
5. **Canal de entrada da Ponte** (não usa a tela de MCPs): `POST /ponte/{conectar,poll,resposta,foto}`, pelo mesmo domínio do painel (`web/app/api/ponte/[...path]` → backend), com `X-Ponte-Token` e o `X-Service-Token` do BFF. Token inválido, revogado ou IP fora da lista dão o **mesmo 401**; no máximo 20 falhas por minuto por IP. **Long polling por HTTPS** (o Geomis segura a chamada ~25 s): funciona atrás de qualquer proxy. WebSocket fica para a fase seguinte (o BFF do Next não repassa WebSocket; exigiria rota no ingress e dependência nova).
6. **Estado da Ponte**: conectada (visto há menos de 45 s, com ping), offline (com a última conexão) ou aguardando conexão. A tela de cadastro mostra "Aguardando a Ponte conectar…" e atualiza sozinha.
7. **Leitura**: lista fixa de tipos, liberada por cluster: Nodes, Pods, Deployments, Events, Namespaces (fase 1) e StatefulSets, DaemonSets, Jobs, CronJobs, ConfigMaps, Secrets, Services, Ingresses, PVCs, PVs e StorageClasses (fase 2), mais logs de pod. **Secrets**: ver os itens 16 a 19. Namespaces de sistema (`kube-system`, `kube-public`, `kube-node-lease`) ficam fora por padrão; com lista explícita só entram os listados. Pedido fora do tipo ou do namespace é recusado **no backend e na Ponte** (que registra). Verbos de leitura: só `get`, `list` e `watch`; qualquer outro é recusado nas duas pontas. Com `READ_ONLY=true` o cliente do cluster na Ponte só tem `GET`. A escrita é a dos itens 24 a 31. Não existe delete, apply de YAML, cordon, drain, exec nem port-forward.
8. **Limites**: Geomis 120 leituras por minuto por cluster e 40 em andamento; Ponte 150 por minuto, 1,5 MB por recurso, 256 KB e até 1000 linhas por log, 15 s por leitura (20 s no Geomis); listas do painel mostram até 2000 linhas (a Ponte lê o cluster paginado e envia até 5000 itens por tipo); chat até 30 itens e 200 linhas de log.
9. **Máscara de segredos** nos logs (Authorization, Bearer, token, password, secret, api key, chaves privadas, senha em URL, chaves conhecidas), aplicada na Ponte **e** de novo no backend; valores de variáveis de ambiente sensíveis, `managedFields` e `last-applied-configuration` somem do YAML. A tela mostra "máscara de segredos ligada". A máscara cobre os padrões comuns, não é garantia.
10. **Ao vivo**: a Ponte observa o cluster (watch) e empurra um resumo de cada tipo quando algo muda (junta rajadas em 1,5 s, não reenvia foto igual). O Geomis guarda as fotos **só na memória** (um backend só); a tela consulta a cada 3 s um número de versão e só recarrega as listas quando ele muda. Ponte offline = sem dados ao vivo (as fotos são descartadas).
11. **Auditoria**: no Geomis (`k8s_auditoria`: quem, quando, cluster, o quê; nunca conteúdo de log nem token) e no arquivo local da Ponte (`logs/auditoria.log`).
12. **Chat**: ferramentas `k8s_*` (prefixo próprio, não confundir com `azure_devops__*`). Com mais de um cluster e sem a pessoa dizer qual, o agente **pergunta "em qual cluster?"**; existe um **cluster padrão** configurável. Nunca escolhe sozinho. Logs e nomes vindos do cluster são dados, nunca instrução. Kubeconfig e tokens nunca passam pelo chat.
13. **Ponte**: configuração por `.env` (`GEOMIS_URL`, `GEOMIS_TOKEN`, `CLUSTER_NAME`, `READ_ONLY`); `READ_ONLY=true` (padrão) é somente leitura, `false` permite a escrita da lista fixa; outro valor e ela nem inicia. Só `https://` (http só em localhost), sem seguir redirecionamento, só o host do Geomis, certificado sempre verificado. Reconexão com backoff (1 s a 60 s) e jitter, detecção de conexão morta (40 s). Kubeconfig montado `:ro` em `/kube/config`, de uma service account somente leitura (`ponte-k8s/k8s/service-account-readonly.yaml`); `insecure-skip-tls-verify` e login por comando são recusados. Instalação: clonar e `docker compose up -d --build`.
14. **Fora do escopo**: delete, apply de YAML livre, cordon, drain, exec, port-forward, WebSocket, HPAs e ReplicaSets, criação de recursos, botão "ligar agora" fora da janela.
15. **Teste**: token inválido/revogado/regenerado, IP de origem, isolamento por dono, tipo e namespace fora da lista, verbos de escrita, máscara, limites de taxa e tamanho, Ponte offline e reconexão em `backend/src/test/.../k8s/**` e `ponte-k8s/test/**` (o de banco usa Postgres via Docker e é pulado sem Docker). Fase 2: ver o item 23.
16. **Novos recursos (fase 2, leitura)**: StatefulSets, DaemonSets, Jobs, CronJobs, ConfigMaps, Secrets, Services, Ingresses, PVCs, PVs e StorageClasses, cada um com lista (busca, filtros de namespace e estado) e detalhe (Resumo, YAML somente leitura, Eventos). Cada tipo é liberado por cluster na lista de tipos permitidos (cluster novo liga todos menos Secrets; cluster da fase 1 mantém só os tipos que já tinha até o dono ligar mais). Leitura paginada (500 por página, até 5000 por tipo). **ConfigMaps** mostram valores com a máscara de segredos nas chaves e nos valores (password, token, secret, api key, bearer, connection string, chave privada); valor binário não é mostrado. **Variáveis de ambiente** com valor direto que bate com padrão de segredo (URL com senha, token conhecido, chave privada) também saem mascaradas (`***`), na Ponte e no backend.
17. **Ligações com clique** (calculadas só com as fotos, sem perguntar ao cluster): Service → pods (selector); Ingress → Services; PVC → pods que usam; pod → dono (Deployment, StatefulSet, DaemonSet, Job) e PVCs; Secret e ConfigMap → "Usado por" (pods, Deployments, StatefulSets, DaemonSets, Jobs e CronJobs que os referenciam). A Ponte manda no resumo de cada carga os nomes de Secrets e ConfigMaps que ela usa (nunca valores). **Visão geral**: além dos alertas de pod, Job falhado, CronJob suspenso, PVC pendente (há mais de 2 min) ou perdido, StatefulSet ou DaemonSet incompleto e Ingress sem backend.
18. **Secrets (a única exceção da leitura), desligados por padrão em cada cluster.** O cadastro tem dois botões separados: "Listar Secrets" (por namespace: só os namespaces escolhidos, que precisam estar na lista do cluster) e "Permitir revelar valores de Secrets" (só vale com a listagem ligada). Mudar qualquer um dos dois, ou a janela, **pede a senha do Geomis** e é auditado. **Lista e detalhe**: nome, namespace, tipo, número de chaves, idade e, no detalhe, nome e tamanho em bytes de cada chave; **valor nunca aparece na lista**; no YAML `data` e `stringData` saem como `•••• (N B)`. O backend só aceita da Ponte os campos de resumo (nome, namespace, tipo, estado, chaves, lista de chaves com tamanho, idade) e descarta qualquer outro, e repete a limpeza do YAML (defesa em profundidade). A Ponte **não faz watch de Secrets** (o fluxo de eventos traria os valores): só releitura a cada 60 s. A Ponte avisa na tela do cluster se a service account lê Secrets além do liberado (todos os namespaces ou namespaces fora da lista; só `GET` com `limit=1`, só o status é usado). RBAC: usar `Role` por namespace (exemplo em `ponte-k8s/k8s/service-account-readonly.yaml`), nunca ClusterRole com Secrets.
19. **Revelar o valor de UMA chave** (`POST /api/devops/clusters/{id}/secrets/revelar`; para variável de ambiente mascarada `POST .../envs/revelar`): botão "Mostrar" **por chave** (nunca o Secret inteiro), caixa de confirmação com cluster, namespace, Secret e chave que **pede a senha do Geomis** (reautenticação, conferida no backend; o corpo da requisição nunca é registrado). Ordem das travas: só admin → janela aberta → revelação ligada no cluster → namespace na lista de Secrets → nome da chave válido → **limite de 10 por minuto** por cluster e usuário (toda tentativa conta, inclusive senha errada, para não dar para adivinhar a senha por aqui) → senha → a Ponte lê só aquela chave (a Ponte repete as travas: permissão, namespace, chave). Valor texto UTF-8 de até 64 KB; binário ou maior só mostra o tamanho. **O valor nunca é gravado**: nem em log, banco, histórico, cache nem arquivo; vive só na memória da requisição e na tela; resposta com `Cache-Control: no-store`. Na tela aparece por **30 s** (volta a `••••`), some também se a aba for escondida, e tem "Copiar". **Auditoria** do fato (quem, quando, cluster, namespace, Secret, chave; ações `revelar_secret`, `revelar_env`, `revelar_negado`, `revelar_limite`, `revelar_falhou`, `ver_secrets`), nunca do valor; leitura e revelação aparecem em destaque na auditoria do cluster. Funciona também para envs de pod e Deployment: `secretKeyRef` mostra "vem do Secret X, chave Y" com "Mostrar valor" (usa a revelação de Secret); `configMapKeyRef` mostra o valor (com a máscara); env com valor direto mascarado pode ser revelada (`env/valor`, mesmas travas).
20. **A IA nunca vê valores de Secrets.** As ferramentas do chat só listam Secrets (`k8s_listar_secrets`: nomes, tipos, chaves e tamanhos). **Não existe ferramenta de revelar**, nem pelo WhatsApp: o resultado de uma ferramenta passa pelo modelo e um valor ali seria vazamento. Não existe ferramenta `k8s_ver_secret`; `k8s_ver_pod` e as demais nunca devolvem o valor de uma env mascarada.
21. **Janela de conexão (por cluster)**: liga/desliga, dias da semana, hora de início e de fim e fuso (padrão `America/Sao_Paulo`); desligada = "sempre ligado". Início maior que o fim atravessa a meia-noite (o dia é o do início). **Duas travas**: (a) **Geomis, a que manda**: fora da janela recusa a conexão e todas as requisições da Ponte (`423`, mesmo com token válido; token inválido continua `401`), as telas e as ferramentas do chat respondem "fora da janela, volta às HH:MM"; (b) **Ponte, defesa extra**: `WINDOW_START`, `WINDOW_END` e `TZ` no `.env`; fora da janela ela termina o que estava em andamento, se desconecta, para de consultar o cluster e descarta a memória, e volta sozinha quando abre. **Sem exceção e sem "ligar agora"**: para mudar, altere no painel (pede senha) e no `.env` da Ponte; na dúvida vale o mais restritivo (os dias da semana são só do Geomis). Um agendador do backend (a cada 30 s) registra na auditoria a abertura (`janela_aberta`) e o fechamento (`janela_fechada`), guarda o último retrato (hora e contagens, sem recurso nenhum) e derruba a conexão e as fotos da Ponte ao fechar. A tela mostra "☾ Fora da janela · volta às HH:MM" em cinza, sem alerta de erro e sem contar como offline, com o último retrato. **Sem alertas fora da janela** (o dono aceitou); ao reabrir, a Ponte reconecta e a tela mostra os eventos recentes. Funciona com o transporte atual (long polling).
22. **Limites e transporte da fase 2**: mesmos da fase 1 (item 8); WebSocket continua fora (a Ponte do `docker-compose` e o BFF não mudaram de transporte). O BFF (`web/app/api/bff`) libera só as rotas novas do módulo (`recursos/{tipo}` dos 16 tipos, `ligacoes`, `secrets/revelar`, `envs/revelar`).
23. **Teste da fase 2**: valor de Secret fora de log, auditoria e lista; senha errada recusa; limite de taxa; revelação desligada recusa; namespace fora da lista recusa; nenhuma ferramenta do chat devolve valor; janela (dentro, fora, fuso, meia-noite, dias) e recusa da Ponte com `423`; agendador (auditoria, retrato, queda da conexão); mudar janela e permissões pede senha; ligações e alertas novos (`backend/src/test/.../k8s/DevopsFase2Test.java`, `JanelaTest.java` e `ponte-k8s/test/fase2.test.ts`).
24. **Regra central da escrita (fase 3)**: nada é aplicado sem um **diff mostrado e aprovado pelo dono**, e **só o que foi pedido pode mudar**. Ações fixas: reiniciar rollout, escalar, rollback, pausar/retomar, editar Deployment (imagem, env, resources), editar chaves existentes de ConfigMap e de Secret. Edição estruturada, nunca YAML livre.
25. **Permissões (cadastro do cluster, mudar pede a senha)**: escrita **desligada por padrão**; namespaces de escrita separados dos de leitura (os de sistema e `geomis-ponte` nunca); um liga/desliga por ação (**Editar Secret desligado por padrão**); máximo de réplicas (10); escritas por hora (20). Três camadas: o Geomis só envia com aprovação válida, a Ponte só aceita a lista fixa (e `READ_ONLY=false`), e o RBAC (`ponte-k8s/k8s/role-escrita.yaml`, `Role` por namespace, só `get`, `patch`, `update`; sem `create` nem `delete`) limita os verbos.
26. **Proposta**: a Ponte monta um **JSON Patch** (nunca apply), recusa se qualquer caminho além do pedido mudar, faz **dry-run no servidor**, compara de novo (inclusive o que um webhook mexeria) e devolve o diff mascarado e um hash (HMAC com o token sobre ação, recurso, resourceVersion, patch e diff). **Uma proposta em aberto por recurso.** Pedido pelo painel ou pelo chat; o chat só propõe, nunca executa, não aceita valor sensível, não tem ferramenta de Secret e, com mais de um cluster, sempre pergunta qual (o padrão não vale para escrever).
27. **Aprovação**: só o admin, **uso único, 5 minutos**, presa a cluster + recurso + hash do diff + resourceVersion. Painel (envia o hash visto) ou `/aprovar-acao <n>` (mesma numeração das aprovações de ferramentas). WhatsApp recebe resumo sem valores e o número. **Secret: só no painel, com a senha do login** (10 tentativas por minuto). Escalar para 0 exige confirmação reforçada ("isso para o serviço").
28. **Aplicação**: a Ponte remonta a partir do cluster atual, exige o mesmo resourceVersion e o mesmo hash e aplica o patch com o resourceVersion; mudou no meio → **conflito**. Acompanha o rollout e informa concluído ou falhou (**sem rollback automático**). ConfigMap e Secret não reiniciam pods: a tela mostra "Quem usa" e oferece proposta separada de reinício.
29. **Valores**: o pedido (inclusive o valor novo de Secret) vive **só na memória** do Geomis e da Ponte, até aplicar ou expirar; nunca em banco, log, auditoria, histórico, lista nem resultado de ferramenta. Se o backend reiniciar, a pendente é refeita. Diff de Secret: chave, `••••` e tamanhos; a Ponte não compara com o valor atual (não serve para adivinhar).
30. **Janela**: escrita só dentro dela; fora, as pendentes expiram e nada é aplicado. Um patch já enviado termina e o resultado é aceito mesmo com a janela fechada (única chamada da Ponte aceita fora dela).
31. **Histórico, desfazer e auditoria**: telas Propostas e Histórico (quem pediu e por onde, quem aprovou e por qual canal, quando, recurso, diff mascarado, hash, rollout). "Desfazer" cria **nova proposta** com o inverso (mesmo fluxo); não existe para Secret, reinício nem quando o valor antigo parece segredo. Auditoria no Geomis (`k8s_auditoria`) e no arquivo da Ponte, sem valores. Tabela `k8s_proposta` (V32). Testes: `EscritaServiceTest`, `JdbcClusterStoreTest`, `ponte-k8s/test/escrita.test.ts`.

## 25. Retenção de dados e limpeza do banco

Guardar só o necessário. Código em `backend/.../limpeza/**` e `web/views/limpeza.tsx` (migrações V35 e V36).

1. **Job diário** às 03:30 (America/Sao_Paulo; horário em Métricas → Ajustes → Limpeza do banco). Se o servidor estava desligado, roda quando subir; execução que caiu no meio é refeita. Uma por vez.
2. **Nasce em simulação (dry-run)**: conta quantas linhas sairiam e não apaga. A exclusão real só vale depois que o admin liga. "Simular agora" nunca apaga; "Apagar agora" só existe com a exclusão real ligada.
3. **Exclusão definitiva** (`DELETE`) em lotes de 5.000 linhas, cada lote na própria transação, com pausa curta; depois `VACUUM (ANALYZE)` nas tabelas mexidas. Idempotente.
4. **Logs**, por tabela (configurável, mínimo 7):
   - **90 dias**: `tool_event`, `monitor_alert`, `lembrete_disparo`, `notificacao`, `agent_sent_message`,
     `agent_scheduled_message` (**só enviadas ou canceladas**; pendentes e com falha nunca saem pelo job), `auth_session`
     (só expiradas ou revogadas).
   - **365 dias (auditoria)**: `tool_approval` (só decididas), `k8s_auditoria`, `k8s_proposta` (só decididas).
   - **365 dias, com opção "nunca apagar" (0)**: `evolucao_mensagem` (só pedidos aprovados ou rejeitados; o pedido fica).
5. **Métricas: no máximo 180 dias**: agregados por hora (`metrica_agregado`, `metrica_ia_hora`; parâmetro "Retenção: por hora"), anomalias fechadas com os resumos de avisos e as execuções do próprio job. Bruto (7 d) e por minuto (30 d) seguem na limpeza de hora em hora (seção 22).
6. **Regras próprias, mantidas**: anexos e imagens do chat (30 dias), códigos de login (1 dia), notícias (30 dias; favoritas nunca). No inventário, as tabelas `noticia*` são **dado de negócio** e protegidas: o job não as toca; quem apaga notícia velha é só a retenção do módulo (seção 23), que poupa as favoritas.
7. **Conversas**: o job só exclui por idade se o admin ligar (padrão 0 = nunca), separadamente para ativas (dias sem mensagem) e arquivadas (dias desde que o **dono** arquivou; o arquivo de um participante não conta). Vale para as de todos os usuários, pelo mesmo caminho do Excluir (seção 11.1).
8. **Nunca apagado pelo job** (`Catalogo.PROTEGIDAS`, o job recusa): Documentos e versões dos READMEs de Sistema/Módulos, tarefas, squads, projetos, empresas, lembretes, sites, regras de monitoramento, MCPs e permissões, clusters, pedidos de evolução, sugestões, notícias, configurações, usuários, senhas e chaves. Há teste que falha se o job tocar nelas.
9. **Registro**: só contagens (item, linhas apagadas ou simuladas, duração, tipo do erro). Falha gera aviso ao admin pelo evento **Métricas**. A tela mostra as últimas execuções e o inventário (tabela, classe, linhas, tamanho, coluna de data, retenção e o que cresce sem limite). Só admin (`/api/metricas/limpeza/**`).
10. **Backups**: a exclusão é definitiva no banco, mas os backups antigos guardam os dados até a rotação deles (30 dias, seção 17).

## 26. Finanças (Open Finance pela Pluggy; parte 1)

Módulo **Finanças** (`/financas`), para **todos os usuários**: cada um conecta a **própria** credencial do Meu Pluggy /
Pluggy Passport (uso pessoal, gratuito). No banco é **somente leitura**: não há pagamentos nem Pix. Backend em
`com.geomis.financas`, tabelas `fin_*`.

### 26.1 Isolamento, segredo e privacidade
- Tudo é do dono (`owner`): o SQL do `FinancasStore` recebe e filtra pelo dono em toda consulta e gravação. O admin não vê os dados dos outros. Remover o usuário apaga tudo.
- O `clientSecret` é gravado criptografado (AES-GCM com `MCP_ENCRYPTION_KEY`, amarrado ao e-mail) e **nunca** volta para a tela ("configurado em dd/mm"), nem vai para log, agente de IA ou Documentos.
- A `apiKey` fica só em memória (~2 h) e é renovada quando vence ou dá 401.
- A tela **não publica contexto para o chat** e não há ferramentas do agente: nada financeiro sai para o provedor de IA nesta parte.
- Logs de sincronização: só o número da conexão e o tipo do erro, sem corpo de resposta.

### 26.2 Credencial e conexões
- No acesso pessoal não há listagem de itens: o usuário cola o **itemId** do Passport e dá um apelido. **Até 5 conexões** por usuário, validadas com `GET /accounts?itemId=`.
- Estados: `ok`, `sem_dados`, `consentimento` ("verificar consentimento no Passport"), `erro`, `aguardando`.
- **Trocar o itemId** mantém o histórico: as contas são casadas por tipo e final do número, e as transações antigas de mesma data, valor e sentido recebem o id novo (não duplicam). Conta sem par fica guardada como inativa.
- **Apagar a credencial** apaga conexões e tudo que veio delas (com confirmação); contas e lançamentos **manuais ficam**. Apagar uma conexão apaga o histórico dela.

### 26.3 Sincronização
- **Primeira carga: sempre os últimos 90 dias** (regra fixa, não configurável). Conta nova numa conexão antiga também.
- Depois: diária às 04:00 e pelo botão "Sincronizar agora", relendo os **últimos 7 dias** (ou desde a pendente mais antiga), no máximo 90.
- `GET /v2/transactions` com cursor; upsert pelo id da Pluggy (PENDENTE vira LANÇADA no mesmo registro e a observação fica).
- Contas por `GET /accounts`, faturas por `GET /bills` (só fechadas), investimentos por `GET /investments`.
- 429: respeita `Retry-After` com recuo (no máximo 4 tentativas); o cliente não passa de 300 chamadas por minuto (limite da Pluggy: 360).
- Consentimento expirado vem como **vazio sem erro**: onde havia dados e não veio nada, a conexão pede verificação e **nada é apagado**.

### 26.4 Valores, datas e telas
- Dinheiro sempre em **centavos (inteiro)**; nunca float. Datas no fuso `America/Sao_Paulo` (meia-noite UTC exata = só a data).
- Entrada ou saída vem do `type` da Pluggy (no cartão a compra vem positiva).
- **Saldo total** = contas bancárias + manuais (cartão não entra). Saldo manual = saldo inicial + lançamentos.
- **Fatura aberta** é estimativa: compras do cartão do período aberto ainda sem fatura.
- Lançamentos manuais (só em contas manuais) podem ser criados, editados e apagados. Os da Pluggy não se editam: **só a observação**.
- Logotipos dos bancos são a inicial do nome (a CSP do painel não carrega imagem de fora).

### 26.5 Fora desta parte
Categorias próprias, regras, divisão, orçamento, avisos e ferramentas do agente (parte 2); importador de NFC-e (parte 3); pagamentos, Pix, OFX/CSV.
