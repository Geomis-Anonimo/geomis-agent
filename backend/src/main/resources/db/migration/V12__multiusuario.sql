-- Multiusuário (REGRAS.md, seção 19). Cada usuário tem o próprio espaço: a coluna "owner" (e-mail) separa
-- os dados, e o Hibernate filtra por ela (@TenantId). Os dados que já existem passam para o admin na V13
-- (migração Java: o e-mail vem de ALLOWED_EMAILS e não fica escrito em arquivo nenhum).

-- Apaga as UNIQUE/PK de uma tabela pelo conjunto de colunas (não depende do nome da constraint).
CREATE FUNCTION pg_temp.drop_unique(tbl text, cols text[]) RETURNS void AS $$
DECLARE c record;
BEGIN
  FOR c IN
    SELECT k.conname FROM pg_constraint k
    WHERE k.conrelid = tbl::regclass AND k.contype IN ('u', 'p')
      AND (SELECT array_agg(a.attname::text ORDER BY a.attname::text) FROM pg_attribute a
           WHERE a.attrelid = k.conrelid AND a.attnum = ANY (k.conkey))
          = (SELECT array_agg(x ORDER BY x) FROM unnest(cols) x)
  LOOP
    EXECUTE format('ALTER TABLE %s DROP CONSTRAINT %I', tbl, c.conname);
  END LOOP;
END $$ LANGUAGE plpgsql;

-- ---------- usuários ----------
-- Admin = e-mail em ALLOWED_EMAILS (não é coluna: muda no ambiente). Aqui ficam os usuários cadastrados
-- pelo admin e o nome de cada um (o admin também ganha uma linha no 1º login, só para o nome).
CREATE TABLE app_user (
  id               BIGSERIAL    PRIMARY KEY,
  email            VARCHAR(255) NOT NULL UNIQUE,
  nome             VARCHAR(120) NOT NULL,
  ativo            BOOLEAN      NOT NULL DEFAULT TRUE,
  -- "Usar a chave de API do admin" até esta data (null = não usa). Nunca a assinatura do admin.
  chave_admin_ate  TIMESTAMPTZ,
  criado_por       VARCHAR(255),
  criado_em        TIMESTAMPTZ  NOT NULL DEFAULT now(),
  CHECK (email = lower(email))
);

-- Chaves de IA de cada usuário (criptografadas com MCP_ENCRYPTION_KEY, como as credenciais de MCP).
CREATE TABLE ai_credential (
  id          BIGSERIAL    PRIMARY KEY,
  owner       VARCHAR(255) NOT NULL CHECK (owner <> '*'),
  provedor    VARCHAR(12)  NOT NULL CHECK (provedor IN ('anthropic', 'openai', 'compat')),
  api_key_enc TEXT         NOT NULL,
  key_hint    VARCHAR(8),
  base_url    VARCHAR(300),            -- só compat (OpenRouter e afins)
  modelo      VARCHAR(120),            -- só compat
  atualizado_em TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (owner, provedor)
);

-- Configurações do sistema (não são de um usuário): WhatsApp para usuários, limite de números.
CREATE TABLE sistema_config (
  chave       VARCHAR(60)  PRIMARY KEY,
  valor       TEXT,
  atualizado_em TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- WhatsApp de cada usuário: uma instância da Evolution por usuário. O admin usa EVOLUTION_INSTANCE (sem linha).
CREATE TABLE whatsapp_instancia (
  owner       VARCHAR(255) PRIMARY KEY CHECK (owner <> '*'),
  instancia   VARCHAR(60)  NOT NULL UNIQUE,
  criado_em   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- ---------- dono em cada tabela de dados ----------
ALTER TABLE app_setting             ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE monitor_rule            ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE monitor_alert           ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE mcp_server              ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE tool_permission         ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE tool_event              ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE tool_approval           ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE lembrete                ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE squad                   ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE projeto                 ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE tarefa                  ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE empresa                 ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE doc_node                ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE site                    ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE notification_rule       ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE push_subscription       ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE agent_write_target      ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE agent_scheduled_message ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE whatsapp_group          ADD COLUMN owner VARCHAR(255) CHECK (owner <> '*');
ALTER TABLE agent_conversation      ADD CONSTRAINT agent_conversation_owner_valido CHECK (owner <> '*');

-- Chaves naturais viram id + única por dono
ALTER TABLE app_setting ADD COLUMN id BIGSERIAL;
SELECT pg_temp.drop_unique('app_setting', ARRAY['setting_key']);
ALTER TABLE app_setting ADD PRIMARY KEY (id);
ALTER TABLE app_setting ADD CONSTRAINT ux_app_setting_owner_key UNIQUE (owner, setting_key);

ALTER TABLE tool_permission ADD COLUMN id BIGSERIAL;
SELECT pg_temp.drop_unique('tool_permission', ARRAY['tool_key']);
ALTER TABLE tool_permission ADD PRIMARY KEY (id);
ALTER TABLE tool_permission ADD CONSTRAINT ux_tool_permission_owner_key UNIQUE (owner, tool_key);

ALTER TABLE notification_rule ADD COLUMN id BIGSERIAL;
SELECT pg_temp.drop_unique('notification_rule', ARRAY['event', 'channel']);
ALTER TABLE notification_rule ADD PRIMARY KEY (id);
ALTER TABLE notification_rule ADD CONSTRAINT ux_notification_rule_owner UNIQUE (owner, event, channel);

ALTER TABLE whatsapp_group ADD COLUMN id BIGSERIAL;
SELECT pg_temp.drop_unique('whatsapp_group', ARRAY['jid']);
ALTER TABLE whatsapp_group ADD PRIMARY KEY (id);
ALTER TABLE whatsapp_group ADD CONSTRAINT ux_whatsapp_group_owner_jid UNIQUE (owner, jid);

-- Únicas globais que passam a ser por dono (site.slug continua global: é o subdomínio)
SELECT pg_temp.drop_unique('mcp_server', ARRAY['slug']);
ALTER TABLE mcp_server ADD CONSTRAINT ux_mcp_server_owner_slug UNIQUE (owner, slug);
SELECT pg_temp.drop_unique('squad', ARRAY['slug']);
ALTER TABLE squad ADD CONSTRAINT ux_squad_owner_slug UNIQUE (owner, slug);
SELECT pg_temp.drop_unique('squad', ARRAY['pasta']);
ALTER TABLE squad ADD CONSTRAINT ux_squad_owner_pasta UNIQUE (owner, pasta);
SELECT pg_temp.drop_unique('projeto', ARRAY['pasta']);
ALTER TABLE projeto ADD CONSTRAINT ux_projeto_owner_pasta UNIQUE (owner, pasta);
SELECT pg_temp.drop_unique('empresa', ARRAY['slug']);
ALTER TABLE empresa ADD CONSTRAINT ux_empresa_owner_slug UNIQUE (owner, slug);
SELECT pg_temp.drop_unique('empresa', ARRAY['pasta']);
ALTER TABLE empresa ADD CONSTRAINT ux_empresa_owner_pasta UNIQUE (owner, pasta);
SELECT pg_temp.drop_unique('doc_node', ARRAY['path']);
ALTER TABLE doc_node ADD CONSTRAINT ux_doc_node_owner_path UNIQUE (owner, path);
SELECT pg_temp.drop_unique('push_subscription', ARRAY['endpoint']);
ALTER TABLE push_subscription ADD CONSTRAINT ux_push_subscription_owner_endpoint UNIQUE (owner, endpoint);
SELECT pg_temp.drop_unique('agent_write_target', ARRAY['chat_jid']);
ALTER TABLE agent_write_target ADD CONSTRAINT ux_write_target_owner_chat UNIQUE (owner, chat_jid);
DROP INDEX IF EXISTS ux_monitor_rule_active_chat;
CREATE UNIQUE INDEX ux_monitor_rule_owner_active_chat ON monitor_rule (owner, chat_jid) WHERE active;

-- Índices do filtro por dono nas listas mais usadas
CREATE INDEX ix_lembrete_owner ON lembrete (owner);
CREATE INDEX ix_tarefa_owner ON tarefa (owner, squad_id);
CREATE INDEX ix_tool_event_owner ON tool_event (owner, created_at DESC);
CREATE INDEX ix_tool_approval_owner ON tool_approval (owner, created_at DESC);
CREATE INDEX ix_monitor_alert_owner ON monitor_alert (owner, created_at DESC);

-- ---------- conversas compartilhadas ----------
-- PRIVADO: só o dono. COMPARTILHADO: o dono e quem está em agent_conversation_share. PUBLICO: todos os
-- usuários logados do app (nunca a internet). Quem participa escreve na mesma conversa.
ALTER TABLE agent_conversation
  ADD COLUMN visibilidade VARCHAR(14) NOT NULL DEFAULT 'PRIVADO'
    CHECK (visibilidade IN ('PRIVADO', 'COMPARTILHADO', 'PUBLICO'));
CREATE INDEX ix_agent_conversation_publica ON agent_conversation (visibilidade, last_message_at DESC)
  WHERE visibilidade <> 'PRIVADO';

CREATE TABLE agent_conversation_share (
  conversation_id  VARCHAR(80)  NOT NULL REFERENCES agent_conversation(conversation_id) ON DELETE CASCADE,
  email            VARCHAR(255) NOT NULL,
  PRIMARY KEY (conversation_id, email)
);
CREATE INDEX ix_conversation_share_email ON agent_conversation_share (email);

-- Autor de cada mensagem (e-mail) e o papel "comment" (/apenas-comentario: o agente nunca lê)
ALTER TABLE conversation_message ADD COLUMN author VARCHAR(255);
DO $$
DECLARE c record;
BEGIN
  FOR c IN SELECT conname FROM pg_constraint
           WHERE conrelid = 'conversation_message'::regclass AND contype = 'c'
  LOOP
    EXECUTE format('ALTER TABLE conversation_message DROP CONSTRAINT %I', c.conname);
  END LOOP;
END $$;
ALTER TABLE conversation_message ADD CONSTRAINT conversation_message_role_check
  CHECK (role IN ('user', 'assistant', 'comment'));
