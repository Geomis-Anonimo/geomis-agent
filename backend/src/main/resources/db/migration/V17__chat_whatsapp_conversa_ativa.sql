-- Ligação "chat do WhatsApp -> conversa ativa" (/continuar-conversa). Sem linha, o chat usa a conversa própria (id = JID).
CREATE TABLE whatsapp_chat_link (
  chat_jid        VARCHAR(120) PRIMARY KEY,
  conversation_id VARCHAR(80)  NOT NULL REFERENCES agent_conversation (conversation_id) ON DELETE CASCADE,
  updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
