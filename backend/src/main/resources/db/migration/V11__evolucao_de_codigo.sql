-- Evolução do código pelo painel (REGRAS.md, seção 18). Um pedido = uma branch agente/* e, quando há
-- mudança, um Pull Request. A conversa com o agente que escreve o código fica em evolucao_mensagem.
CREATE TABLE evolucao_pedido (
  id             UUID PRIMARY KEY,
  owner          VARCHAR(200) NOT NULL,
  titulo         VARCHAR(120) NOT NULL,
  branch         VARCHAR(120) NOT NULL UNIQUE,
  status         VARCHAR(20)  NOT NULL,
  rodada         INTEGER      NOT NULL DEFAULT 0,
  run_id         BIGINT,
  run_url        VARCHAR(300),
  pr_numero      INTEGER,
  pr_url         VARCHAR(300),
  testado_sha    VARCHAR(40),
  merge_sha      VARCHAR(40),
  despachado_em  TIMESTAMPTZ,
  criado_em      TIMESTAMPTZ  NOT NULL DEFAULT now(),
  atualizado_em  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX evolucao_pedido_status ON evolucao_pedido (status);

CREATE TABLE evolucao_mensagem (
  id         BIGSERIAL PRIMARY KEY,
  pedido_id  UUID         NOT NULL REFERENCES evolucao_pedido (id) ON DELETE CASCADE,
  autor      VARCHAR(10)  NOT NULL,
  texto      TEXT         NOT NULL,
  criado_em  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX evolucao_mensagem_pedido ON evolucao_mensagem (pedido_id, id);
