-- Painel: várias conversas por dono, como os "Recentes" do Claude.
-- Cada conversa do painel tem id "web:<uuid>" e dono (e-mail). O WhatsApp continua com uma conversa por grupo.

ALTER TABLE agent_conversation
  ADD COLUMN owner            VARCHAR(160),                       -- e-mail do dono (só conversas do painel)
  ADD COLUMN title            VARCHAR(120),                       -- 1ª mensagem do dono, resumida
  ADD COLUMN created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  ADD COLUMN last_message_at  TIMESTAMPTZ;                        -- null = conversa ainda vazia

-- A conversa antiga "web:<e-mail>" vira a primeira do histórico, com id "web:<uuid>".
-- O uuid é o id público: o navegador só aceita [A-Za-z0-9_-] no caminho.
CREATE TEMP TABLE conversa_migrada AS
SELECT conversation_id AS antigo, 'web:' || gen_random_uuid()::text AS novo, substring(conversation_id FROM 5) AS dono
FROM agent_conversation WHERE conversation_id LIKE 'web:%';

UPDATE agent_conversation c SET conversation_id = m.novo, owner = m.dono
FROM conversa_migrada m WHERE c.conversation_id = m.antigo;
UPDATE conversation_message x SET conversation_id = m.novo FROM conversa_migrada m WHERE x.conversation_id = m.antigo;
UPDATE tool_event x SET conversation_id = m.novo FROM conversa_migrada m WHERE x.conversation_id = m.antigo;
UPDATE tool_approval x SET conversation_id = m.novo FROM conversa_migrada m WHERE x.conversation_id = m.antigo;

-- Mensagens que existam sem linha em agent_conversation (não deveria acontecer) ficam como estão.
UPDATE agent_conversation c SET
  last_message_at = s.ultima,
  created_at      = s.primeira,
  title           = (SELECT left(regexp_replace(content, '\s+', ' ', 'g'), 80)
                     FROM conversation_message u
                     WHERE u.conversation_id = c.conversation_id AND u.role = 'user'
                     ORDER BY u.created_at LIMIT 1)
FROM (SELECT conversation_id, min(created_at) AS primeira, max(created_at) AS ultima
      FROM conversation_message GROUP BY conversation_id) s
WHERE s.conversation_id = c.conversation_id;

-- Na conversa migrada, todo o histórico volta a valer como contexto ao ser reaberta
UPDATE agent_conversation SET context_since = created_at - interval '1 second', claude_session_id = NULL
WHERE owner IS NOT NULL;

DROP TABLE conversa_migrada;

CREATE INDEX ix_agent_conversation_owner ON agent_conversation(owner, last_message_at DESC);
