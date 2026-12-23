-- Sininho do painel (REGRAS.md 16): guarda os avisos que saíram por push, para o usuário ler depois.
CREATE TABLE notificacao (
  id         BIGSERIAL     PRIMARY KEY,
  owner      VARCHAR(255)  NOT NULL CHECK (owner <> '*'),
  event      VARCHAR(20)   NOT NULL,
  title      VARCHAR(300)  NOT NULL,
  body       VARCHAR(2000) NOT NULL,
  url        VARCHAR(500)  NOT NULL,
  created_at TIMESTAMPTZ   NOT NULL DEFAULT now(),
  read_at    TIMESTAMPTZ
);
CREATE INDEX ix_notificacao_owner ON notificacao (owner, id DESC);
