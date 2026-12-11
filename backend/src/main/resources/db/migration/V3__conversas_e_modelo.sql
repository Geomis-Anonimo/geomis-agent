-- O Geomis passa a ser o dono das conversas: o histórico fica no Postgres,
-- independente do provedor (Claude ou OpenAI). Ver REGRAS.md, seção 11.

-- Configuração de cada conversa: provedor, modelo e sessão do Claude (quando houver)
CREATE TABLE agent_conversation (
  conversation_id    VARCHAR(80)  PRIMARY KEY,      -- JID do grupo do agente, ou "web:<email>"
  provider           VARCHAR(20)  NOT NULL,         -- claude | openai
  model_alias        VARCHAR(40)  NOT NULL,         -- sonnet, opus, haiku, fable, gpt...
  model              VARCHAR(64),                   -- id real do modelo (null = padrão do provedor)
  claude_session_id  VARCHAR(128),                  -- só vale enquanto a conversa segue no Claude
  context_since      TIMESTAMPTZ  NOT NULL DEFAULT now(),  -- /reiniciar-conversa move esta marca
  updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Histórico: só texto do dono e respostas do agente (nada de ferramentas internas)
CREATE TABLE conversation_message (
  id               BIGSERIAL PRIMARY KEY,
  conversation_id  VARCHAR(80)  NOT NULL,
  role             VARCHAR(10)  NOT NULL CHECK (role IN ('user', 'assistant')),
  content          TEXT         NOT NULL,
  provider         VARCHAR(20),
  model            VARCHAR(64),
  created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_conversation_message ON conversation_message(conversation_id, created_at DESC);

-- Migra as sessões antigas (só Claude)
INSERT INTO agent_conversation (conversation_id, provider, model_alias, claude_session_id)
SELECT chat_jid, 'claude', 'sonnet', session_id FROM agent_session;

DROP TABLE agent_session;
