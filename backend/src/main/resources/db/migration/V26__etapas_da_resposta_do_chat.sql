-- Etapas (ferramentas e textos entre elas) da resposta do agente no painel (REGRAS.md 11.5): JSON, só em mensagens "assistant".
ALTER TABLE conversation_message ADD COLUMN steps TEXT;
