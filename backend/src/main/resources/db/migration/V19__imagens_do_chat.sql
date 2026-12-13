-- Imagens enviadas no chat do painel (REGRAS.md 13.2.3). Guarda a imagem (já validada: JPEG, PNG, GIF ou WebP) só
-- para a mensagem em que foi enviada. Apagadas após 30 dias, e junto com o usuário.
CREATE TABLE agent_image (
  id          UUID PRIMARY KEY,
  owner       VARCHAR(200) NOT NULL,
  nome        VARCHAR(200) NOT NULL,
  mime        VARCHAR(20)  NOT NULL,
  bytes       INTEGER      NOT NULL,
  dados       BYTEA        NOT NULL,
  created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX agent_image_created_at ON agent_image (created_at);
CREATE INDEX agent_image_owner ON agent_image (owner);
