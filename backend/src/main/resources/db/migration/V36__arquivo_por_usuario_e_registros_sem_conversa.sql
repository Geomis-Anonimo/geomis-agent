-- Arquivar passa a ser por usuário, quem participa pode sair da conversa, e excluir uma conversa mantém só os
-- metadados das chamadas de ferramentas e aprovações (REGRAS.md 11.1 e 25).

CREATE TABLE agent_conversation_usuario (
  conversation_id VARCHAR(80)  NOT NULL REFERENCES agent_conversation (conversation_id) ON DELETE CASCADE,
  email           VARCHAR(255) NOT NULL,
  archived_at     TIMESTAMPTZ,                     -- arquivada por esta pessoa
  saiu_em         TIMESTAMPTZ,                     -- participante que saiu da conversa
  PRIMARY KEY (conversation_id, email)
);
CREATE INDEX ix_conversation_usuario_email ON agent_conversation_usuario (email, archived_at);

INSERT INTO agent_conversation_usuario (conversation_id, email, archived_at)
SELECT conversation_id, owner, archived_at FROM agent_conversation WHERE archived_at IS NOT NULL AND owner IS NOT NULL;

ALTER TABLE agent_conversation DROP COLUMN archived_at;

ALTER TABLE tool_event    ALTER COLUMN conversation_id DROP NOT NULL;
ALTER TABLE tool_approval ALTER COLUMN conversation_id DROP NOT NULL;
