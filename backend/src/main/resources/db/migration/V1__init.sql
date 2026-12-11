CREATE TABLE app_user (
  id             BIGSERIAL PRIMARY KEY,
  email          VARCHAR(255) NOT NULL UNIQUE,
  password_hash  VARCHAR(255) NOT NULL,
  created_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Configurações chave/valor (ex.: agent_group_jid)
CREATE TABLE app_setting (
  setting_key    VARCHAR(100) PRIMARY KEY,
  setting_value  TEXT,
  updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE monitor_rule (
  id              BIGSERIAL PRIMARY KEY,
  chat_jid        VARCHAR(64)  NOT NULL,
  chat_name       VARCHAR(255) NOT NULL,
  is_group        BOOLEAN      NOT NULL,
  keywords        TEXT[]       NOT NULL DEFAULT '{}',
  notify_mention  BOOLEAN      NOT NULL DEFAULT TRUE,
  active          BOOLEAN      NOT NULL DEFAULT TRUE,
  created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
  removed_at      TIMESTAMPTZ
);
-- Uma conversa só pode ter uma regra ativa
CREATE UNIQUE INDEX ux_monitor_rule_active_chat ON monitor_rule(chat_jid) WHERE active;

-- IDs das mensagens enviadas pelo agente (anti-loop)
CREATE TABLE agent_sent_message (
  message_id  VARCHAR(128) PRIMARY KEY,
  sent_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Histórico do que disparou alerta
CREATE TABLE monitor_alert (
  id          BIGSERIAL PRIMARY KEY,
  rule_id     BIGINT NOT NULL REFERENCES monitor_rule(id),
  sender      VARCHAR(255),
  excerpt     TEXT,
  reason      VARCHAR(255) NOT NULL,
  created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_monitor_alert_created ON monitor_alert(created_at DESC);

-- Sessão de conversa do agente (Agent SDK) por chat
CREATE TABLE agent_session (
  chat_jid    VARCHAR(64) PRIMARY KEY,
  session_id  VARCHAR(128) NOT NULL,
  updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
