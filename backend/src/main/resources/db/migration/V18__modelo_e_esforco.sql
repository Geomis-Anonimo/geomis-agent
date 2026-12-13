-- Escolha de modelo e esforço (REGRAS.md 11.2): esforço por conversa e padrão de cada dono para conversas novas.
ALTER TABLE agent_conversation ADD COLUMN effort VARCHAR(10);                 -- baixo|medio|alto|extra|max (null = padrão do modelo)
ALTER TABLE agent_conversation ALTER COLUMN model_alias TYPE VARCHAR(100);    -- "claude:<id>" / "openai:<id>" cabem

-- Padrão de cada dono: usado quando uma conversa nova nasce (a troca no chat vale só para aquela conversa)
CREATE TABLE agent_default_model (
  owner       VARCHAR(255) PRIMARY KEY CHECK (owner <> '*'),
  model_alias VARCHAR(100) NOT NULL,
  effort      VARCHAR(10),
  updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
