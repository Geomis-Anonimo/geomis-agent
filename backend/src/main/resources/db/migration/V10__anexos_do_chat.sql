-- Arquivos anexados no chat do painel (transcrições em TXT ou PDF). Guarda só o texto extraído,
-- para a mensagem e para o agente reler depois (geomis__ler_anexo). Apagados após 30 dias.
CREATE TABLE agent_attachment (
  id          UUID PRIMARY KEY,
  owner       VARCHAR(200) NOT NULL,
  nome        VARCHAR(200) NOT NULL,
  tipo        VARCHAR(10)  NOT NULL,
  chars       INTEGER      NOT NULL,
  texto       TEXT         NOT NULL,
  created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX agent_attachment_created_at ON agent_attachment (created_at);
