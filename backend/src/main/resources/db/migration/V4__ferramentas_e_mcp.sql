-- Ferramentas do agente: skills internas do Geomis + MCPs externos. Ver REGRAS.md, seção 12.

CREATE TABLE mcp_server (
  id                BIGSERIAL PRIMARY KEY,
  slug              VARCHAR(40)  NOT NULL UNIQUE,         -- prefixo das ferramentas: <slug>__<ferramenta>
  name              VARCHAR(80)  NOT NULL,
  url               VARCHAR(500) NOT NULL,                -- só https
  auth_type         VARCHAR(20)  NOT NULL,                -- none | bearer | header
  auth_header       VARCHAR(80),                          -- nome do cabeçalho quando auth_type = header
  credential_enc    TEXT,                                 -- AES-256-GCM; a chave fica só no .env
  credential_hint   VARCHAR(8),                           -- últimos 4 caracteres, para mostrar ••••9f2c
  enabled_web       BOOLEAN      NOT NULL DEFAULT TRUE,   -- "Ativo em": chat do painel
  enabled_whatsapp  BOOLEAN      NOT NULL DEFAULT FALSE,  -- "Ativo em": grupo do agente
  status            VARCHAR(20)  NOT NULL DEFAULT 'ok',   -- ok | error
  last_error        VARCHAR(500),
  last_used_at      TIMESTAMPTZ,
  created_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Uma linha por ferramenta (interna ou de MCP) com a permissão escolhida pelo dono
CREATE TABLE tool_permission (
  tool_key      VARCHAR(100) PRIMARY KEY,                 -- geomis__criar_monitoramento, doop__delete_frame
  server_id     BIGINT REFERENCES mcp_server(id) ON DELETE CASCADE,  -- null = skill interna
  remote_name   VARCHAR(100),                             -- nome original da ferramenta no MCP
  description   TEXT,
  input_schema  TEXT         NOT NULL DEFAULT '{"type":"object"}',
  permission    VARCHAR(10)  NOT NULL CHECK (permission IN ('allow', 'ask', 'deny')),
  destructive   BOOLEAN      NOT NULL DEFAULT FALSE,
  updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Registro de toda chamada (também alimenta o "estado de trabalho" na troca de modelo)
CREATE TABLE tool_event (
  id               BIGSERIAL PRIMARY KEY,
  conversation_id  VARCHAR(80)  NOT NULL,
  tool_key         VARCHAR(100) NOT NULL,
  args_summary     VARCHAR(1000),
  result_summary   VARCHAR(1000),
  status           VARCHAR(20)  NOT NULL,                 -- ok | error | blocked | pending | approved | denied
  provider         VARCHAR(20),
  model            VARCHAR(64),
  created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_tool_event_conv ON tool_event(conversation_id, created_at DESC);

-- Pedidos de aprovação ("Perguntar antes")
CREATE TABLE tool_approval (
  id               BIGSERIAL PRIMARY KEY,
  conversation_id  VARCHAR(80)  NOT NULL,
  tool_key         VARCHAR(100) NOT NULL,
  args_json        TEXT         NOT NULL,
  status           VARCHAR(20)  NOT NULL DEFAULT 'pending', -- pending | approved | denied | expired
  result_summary   VARCHAR(1000),
  created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
  expires_at       TIMESTAMPTZ  NOT NULL,
  decided_at       TIMESTAMPTZ
);
CREATE INDEX ix_tool_approval_status ON tool_approval(status, expires_at);
