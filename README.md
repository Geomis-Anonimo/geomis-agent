# Geomis Agent

Agente pessoal: conversa com você pelo painel (PWA) e pelo WhatsApp, monitora grupos, cuida de lembretes,
tarefas, documentos e sites, e usa MCPs com permissões que você controla. As regras do projeto estão em **[REGRAS.md](REGRAS.md)**: leia antes de mudar qualquer coisa.

```
navegador ──HTTPS──▶ Ingress / proxy ──▶ web (Next.js: painel, BFF e sites *.dominio)
                                              │
                         rede interna Docker  ▼
         evolution (WhatsApp) ◀──▶ backend (Spring Boot) ──▶ agent (Claude Agent SDK)
                                              │
                                          postgres
```

## Estrutura

| Pasta | O que é |
|---|---|
| `backend/` | Java 21 + Spring Boot 4.2: login, comandos, monitoramento, lembretes, tarefas, docs, sites, notificações, ferramentas/MCP |
| `agent/` | TypeScript + Claude Agent SDK / OpenAI: a conversa com o agente e a ponte de ferramentas |
| `web/` | Next.js 16: painel (Mesa com painéis, módulos, chat), BFF e servidor dos sites |
| `deploy/` | Kubernetes (Kustomize), cert-manager, Argo CD — ver [deploy/README.md](deploy/README.md) |
| `scripts/` | `security-check.sh` (CVEs) e `importar-api-antiga.py` (lembretes/tarefas da API antiga) |
| `.github/` | CI (testes, audit, Trivy), imagens no GHCR, Dependabot |

## Subir pela primeira vez

1. **Gmail:** ative a verificação em duas etapas na conta e crie uma *senha de app*
   em https://myaccount.google.com/apppasswords. Ela vai em `SMTP_PASSWORD`.

2. Copie e preencha o `.env`:
   ```bash
   cp .env.example .env
   # um segredo diferente para cada variável: openssl rand -hex 32
   ```
   - `ALLOWED_EMAILS`: o(s) e-mail(s) que podem entrar.
   - Claude, preencha **um** dos dois: `CLAUDE_CODE_OAUTH_TOKEN` (uso pessoal, gerado com `claude setup-token`)
     ou `ANTHROPIC_API_KEY` (outra pessoa, chave própria do Console).
   - `AGENT_TOKEN` e `MCP_ENCRYPTION_KEY` também saem do `openssl rand -hex 32`.
     Guarde uma cópia da `MCP_ENCRYPTION_KEY`: sem ela as credenciais de MCP salvas não abrem.

3. Verifique vulnerabilidades e suba:
   ```bash
   ./scripts/security-check.sh
   docker compose up -d --build
   ```

4. O painel fica em `http://localhost:3000` (local, use `COOKIE_SECURE=false` no `.env`).
   Os sites ficam em `http://<nome>.localhost:3000` (Chrome e Firefox resolvem `*.localhost` sozinhos).
   Produção na VPS (Kubernetes): siga [deploy/README.md](deploy/README.md).

5. Entre com o seu e-mail: o código de 6 dígitos chega no Gmail.

6. No painel: **WhatsApp → Conectar WhatsApp** e leia o QR Code. Depois crie no WhatsApp
   um grupo só com você e envie nele `/definir-grupo-agente`.

7. **Documentos → +** importa sua pasta `docs`. Lembretes e tarefas da API antiga:
   `python3 scripts/importar-api-antiga.py api.db > importacao.sql` e rode no Postgres (detalhes em deploy/README.md).

8. **Configurações → Notificações**: escolha os canais, cole o webhook do Discord e ative o push no celular
   (no iPhone, primeiro "Adicionar à Tela de Início").

## Monitor externo

As anomalias são detectadas pela própria API: se ela, o banco ou o servidor caírem, ninguém avisa. Para isso, use um
serviço de uptime fora do servidor (ex.: UptimeRobot, Better Stack ou Uptime Kuma em outra máquina):

- URL: `https://<endereço do painel>/health` (método GET, sem login nem cabeçalho);
- esperado: HTTP 200 com `"status":"ok"`. HTTP 503, erro de conexão ou tempo esgotado = fora do ar;
- intervalo sugerido: 1 a 5 minutos, avisando depois de 2 falhas seguidas, por um canal que não dependa deste servidor.

A resposta traz só `status` e `versao`. A homologação desligada também responde como fora do ar.

## Desenvolvimento

```bash
# backend
cd backend && mvn spring-boot:run          # precisa de Postgres local
mvn test                                    # testes unitários

# agente
cd agent && npm install && npm run dev

# front
cd web && npm install && npm run dev
```

## Segurança

Resumo (detalhes em [REGRAS.md, seção 10](REGRAS.md#10-segurança)):

- Só o front é exposto, e apenas em `127.0.0.1` por padrão.
- Login sem senha: código de 6 dígitos por e-mail, sessões revogáveis.
- Todo endpoint exige credencial, inclusive entre serviços dentro da VPS.
- Segredos obrigatórios, distintos e com no mínimo 32 caracteres; o sistema não sobe sem eles.
- Rode `./scripts/security-check.sh` antes de cada deploy. O Dependabot avisa sobre CVEs novos toda semana.
