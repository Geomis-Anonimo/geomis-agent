-- Módulo Finanças, parte 1 (REGRAS.md 26). Tudo é de um usuário (owner); valores sempre em centavos (inteiro).

CREATE TABLE fin_credencial (
  owner             VARCHAR(255) PRIMARY KEY CHECK (owner <> '*'),
  client_id         VARCHAR(100) NOT NULL,
  client_secret_enc TEXT         NOT NULL,            -- AES-GCM (MCP_ENCRYPTION_KEY); nunca volta para a tela
  status            VARCHAR(12)  NOT NULL DEFAULT 'nao_testado',
  status_msg        VARCHAR(300),
  testada_em        TIMESTAMPTZ,
  atualizada_em     TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE fin_conexao (
  id            BIGSERIAL    PRIMARY KEY,
  owner         VARCHAR(255) NOT NULL CHECK (owner <> '*'),
  item_id       VARCHAR(36)  NOT NULL,
  apelido       VARCHAR(40)  NOT NULL,
  estado        VARCHAR(16)  NOT NULL DEFAULT 'aguardando', -- aguardando | ok | sem_dados | consentimento | erro
  mensagem      VARCHAR(300),
  ultima_sync   TIMESTAMPTZ,                                -- última que deu certo
  ultima_tentativa TIMESTAMPTZ,
  criada_em     TIMESTAMPTZ  NOT NULL DEFAULT now(),
  UNIQUE (owner, item_id)
);

CREATE TABLE fin_conta (
  id                  BIGSERIAL    PRIMARY KEY,
  owner               VARCHAR(255) NOT NULL CHECK (owner <> '*'),
  conexao_id          BIGINT REFERENCES fin_conexao(id) ON DELETE CASCADE, -- null = conta manual
  pluggy_id           VARCHAR(64),
  nome                VARCHAR(120) NOT NULL,
  tipo                VARCHAR(8)   NOT NULL CHECK (tipo IN ('BANK', 'CREDIT', 'MANUAL')),
  subtipo             VARCHAR(30),
  numero              VARCHAR(12),                                          -- só o final (mascarado)
  saldo_cents         BIGINT       NOT NULL DEFAULT 0,                      -- manual: não usado (é calculado)
  bloqueado_cents     BIGINT       NOT NULL DEFAULT 0,
  saldo_inicial_cents BIGINT       NOT NULL DEFAULT 0,
  fecha_em            DATE,
  vence_em            DATE,
  ativa               BOOLEAN      NOT NULL DEFAULT TRUE,                   -- falso: ficou para trás numa troca de itemId
  religar             BOOLEAN      NOT NULL DEFAULT FALSE,                  -- casar transações antigas após troca de itemId
  sincronizada_em     DATE,                                                 -- null = ainda falta a carga de 90 dias
  atualizada_em       TIMESTAMPTZ  NOT NULL DEFAULT now(),
  UNIQUE (owner, pluggy_id)
);
CREATE INDEX ix_fin_conta_conexao ON fin_conta (conexao_id);

CREATE TABLE fin_transacao (
  id            BIGSERIAL    PRIMARY KEY,
  owner         VARCHAR(255) NOT NULL CHECK (owner <> '*'),
  conta_id      BIGINT       NOT NULL REFERENCES fin_conta(id) ON DELETE CASCADE,
  pluggy_id     VARCHAR(64),                                                -- null = lançamento manual
  data          DATE         NOT NULL,                                      -- fuso America/Sao_Paulo
  momento       TIMESTAMPTZ,                                                -- só quando o banco informa a hora
  descricao     VARCHAR(300) NOT NULL,
  valor_cents   BIGINT       NOT NULL CHECK (valor_cents >= 0),
  sentido       VARCHAR(7)   NOT NULL CHECK (sentido IN ('ENTRADA', 'SAIDA')),
  status        VARCHAR(8)   NOT NULL DEFAULT 'LANCADA' CHECK (status IN ('LANCADA', 'PENDENTE')),
  categoria     VARCHAR(120),
  fatura_ref    VARCHAR(64),                                                -- billId da Pluggy
  parcela       INT,
  parcelas      INT,
  observacao    VARCHAR(500),
  sincronizada_em TIMESTAMPTZ,
  criada_em     TIMESTAMPTZ  NOT NULL DEFAULT now(),
  UNIQUE (owner, pluggy_id)
);
CREATE INDEX ix_fin_transacao_data ON fin_transacao (owner, data DESC, id DESC);
CREATE INDEX ix_fin_transacao_conta ON fin_transacao (conta_id, data);

CREATE TABLE fin_fatura (
  id           BIGSERIAL    PRIMARY KEY,
  owner        VARCHAR(255) NOT NULL CHECK (owner <> '*'),
  conta_id     BIGINT       NOT NULL REFERENCES fin_conta(id) ON DELETE CASCADE,
  pluggy_id    VARCHAR(64)  NOT NULL,
  vencimento   DATE         NOT NULL,
  total_cents  BIGINT       NOT NULL,
  minimo_cents BIGINT,
  UNIQUE (owner, pluggy_id)
);

CREATE TABLE fin_investimento (
  id            BIGSERIAL    PRIMARY KEY,
  owner         VARCHAR(255) NOT NULL CHECK (owner <> '*'),
  conexao_id    BIGINT       NOT NULL REFERENCES fin_conexao(id) ON DELETE CASCADE,
  pluggy_id     VARCHAR(64)  NOT NULL,
  nome          VARCHAR(160) NOT NULL,
  tipo          VARCHAR(30)  NOT NULL,
  subtipo       VARCHAR(40),
  bruto_cents   BIGINT       NOT NULL,
  liquido_cents BIGINT       NOT NULL,
  vencimento    DATE,
  lido_em       TIMESTAMPTZ  NOT NULL DEFAULT now(),
  UNIQUE (owner, pluggy_id)
);
