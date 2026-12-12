-- Onde o agente pode escrever no WhatsApp além do grupo dele (Configurações → Agente no WhatsApp).
-- Lista vazia = só leitura em todas as outras conversas. Ver REGRAS.md, seções 4.1 e 4.2.
CREATE TABLE agent_write_target (
  id          BIGSERIAL    PRIMARY KEY,
  chat_jid    VARCHAR(120) NOT NULL UNIQUE,       -- grupo (...@g.us) ou contato (<dígitos>@s.whatsapp.net)
  chat_name   VARCHAR(200) NOT NULL,
  is_group    BOOLEAN      NOT NULL,
  created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Mensagens que o agente agendou ("às 15h manda X no grupo Y"). A permissão é conferida de novo na hora do envio.
CREATE TABLE agent_scheduled_message (
  id               BIGSERIAL    PRIMARY KEY,
  chat_jid         VARCHAR(120) NOT NULL,
  chat_name        VARCHAR(200) NOT NULL,
  text             TEXT         NOT NULL,
  send_at          TIMESTAMPTZ  NOT NULL,
  status           VARCHAR(20)  NOT NULL DEFAULT 'pending',   -- pending | sent | failed | canceled
  error            VARCHAR(300),
  conversation_id  VARCHAR(80),                                -- conversa com o agente que pediu
  created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
  sent_at          TIMESTAMPTZ
);
CREATE INDEX ix_agent_scheduled_pending ON agent_scheduled_message(status, send_at);
