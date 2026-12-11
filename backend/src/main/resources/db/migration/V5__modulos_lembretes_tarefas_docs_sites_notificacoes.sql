-- Módulos migrados da API antiga (lembretes, tarefas) + documentos, sites e notificações.
-- Ver REGRAS.md, seções 13 a 16.

-- ---------- Lembretes (mesmas regras da API antiga) ----------
CREATE TABLE lembrete (
  id                  BIGSERIAL PRIMARY KEY,
  titulo              VARCHAR(200) NOT NULL,
  descricao           TEXT,
  mensagem            TEXT,
  rec_tipo            VARCHAR(10)  NOT NULL CHECK (rec_tipo IN ('UNICA', 'DIARIA', 'SEMANAL', 'MENSAL')),
  rec_data_hora       TIMESTAMP,                       -- UNICA (horário local de São Paulo)
  rec_hora            TIME,                            -- DIARIA, SEMANAL, MENSAL
  rec_dia_semana      VARCHAR(10),                     -- SEMANAL: MONDAY..SUNDAY
  rec_dia_mes         SMALLINT CHECK (rec_dia_mes BETWEEN 1 AND 31),
  antecedencia_min    INTEGER      NOT NULL DEFAULT 5 CHECK (antecedencia_min BETWEEN 0 AND 10080),
  contexto_md         VARCHAR(500),
  participantes_json  TEXT         NOT NULL DEFAULT '[]',
  proxima_ocorrencia  TIMESTAMPTZ,
  proximo_disparo     TIMESTAMPTZ,
  ativo               BOOLEAN      NOT NULL DEFAULT TRUE,
  criado_em           TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_lembrete_disparo ON lembrete (ativo, proximo_disparo);

CREATE TABLE lembrete_disparo (
  id           BIGSERIAL PRIMARY KEY,
  lembrete_id  BIGINT      NOT NULL REFERENCES lembrete(id) ON DELETE CASCADE,
  ocorrencia   TIMESTAMPTZ NOT NULL,
  enviado_em   TIMESTAMPTZ NOT NULL DEFAULT now(),
  status       VARCHAR(10) NOT NULL,                   -- ENVIADO | EXPIRADO
  detalhe      VARCHAR(500),
  UNIQUE (lembrete_id, ocorrencia)
);

-- ---------- Tarefas (board: squad > projeto > tarefa) ----------
CREATE TABLE squad (
  id         BIGSERIAL PRIMARY KEY,
  slug       VARCHAR(60)  NOT NULL UNIQUE,
  nome       VARCHAR(120) NOT NULL,
  ordem      INTEGER      NOT NULL DEFAULT 0,
  arquivado  BOOLEAN      NOT NULL DEFAULT FALSE
);

CREATE TABLE projeto (
  id           BIGSERIAL PRIMARY KEY,
  squad_id     BIGINT       NOT NULL REFERENCES squad(id),
  slug         VARCHAR(60)  NOT NULL,
  nome         VARCHAR(120) NOT NULL,
  descricao    TEXT,
  contexto_md  VARCHAR(500),
  arquivado    BOOLEAN      NOT NULL DEFAULT FALSE,
  UNIQUE (squad_id, slug)
);

CREATE TABLE tarefa (
  id               BIGSERIAL PRIMARY KEY,
  squad_id         BIGINT       NOT NULL REFERENCES squad(id),
  projeto_id       BIGINT       REFERENCES projeto(id),
  titulo           VARCHAR(200) NOT NULL,
  descricao        TEXT,
  status           VARCHAR(10)  NOT NULL CHECK (status IN ('A_FAZER', 'FAZENDO', 'BLOQUEADO', 'FEITO')),
  prioridade       VARCHAR(10)  NOT NULL DEFAULT 'MEDIA' CHECK (prioridade IN ('BAIXA', 'MEDIA', 'ALTA', 'URGENTE')),
  tags             TEXT[]       NOT NULL DEFAULT '{}',
  link             VARCHAR(500),
  motivo_bloqueio  VARCHAR(500),
  ordem            INTEGER      NOT NULL DEFAULT 0,
  criada_em        TIMESTAMPTZ  NOT NULL DEFAULT now(),
  atualizada_em    TIMESTAMPTZ  NOT NULL DEFAULT now(),
  concluida_em     TIMESTAMPTZ
);
CREATE INDEX ix_tarefa_coluna ON tarefa (squad_id, status, ordem);

-- ---------- Documentos (árvore estilo VS Code) ----------
CREATE TABLE doc_node (
  id          BIGSERIAL PRIMARY KEY,
  path        VARCHAR(500) NOT NULL UNIQUE,            -- ex.: guardian/projects/x/README.md
  is_folder   BOOLEAN      NOT NULL,
  content     TEXT,
  size_bytes  INTEGER      NOT NULL DEFAULT 0,
  updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- ---------- Sites (estáticos, um subdomínio por site) ----------
CREATE TABLE site (
  id              BIGSERIAL PRIMARY KEY,
  slug            VARCHAR(40)  NOT NULL UNIQUE,
  titulo          VARCHAR(120) NOT NULL,
  acesso          VARCHAR(10)  NOT NULL DEFAULT 'login' CHECK (acesso IN ('publico', 'senha', 'login')),
  senha_hash      VARCHAR(200),
  acesso_versao   INTEGER      NOT NULL DEFAULT 1,     -- muda a cada troca de acesso: derruba quem já entrou
  ultimo_commit   VARCHAR(64),
  sincronizado_em TIMESTAMPTZ,
  criado_em       TIMESTAMPTZ  NOT NULL DEFAULT now(),
  atualizado_em   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE site_file (
  id          BIGSERIAL PRIMARY KEY,
  site_id     BIGINT       NOT NULL REFERENCES site(id) ON DELETE CASCADE,
  path        VARCHAR(200) NOT NULL,
  content     TEXT         NOT NULL,
  updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
  UNIQUE (site_id, path)
);

-- Códigos de uso único para entrar num site com acesso "login" (vale 60 s)
CREATE TABLE site_sso_code (
  code_hash   VARCHAR(64)  PRIMARY KEY,
  site_id     BIGINT       NOT NULL REFERENCES site(id) ON DELETE CASCADE,
  expires_at  TIMESTAMPTZ  NOT NULL
);

-- ---------- Notificações ----------
-- evento x canal. Eventos: LEMBRETE, ALERTA, APROVACAO. Canais: DISCORD, WHATSAPP, PUSH.
CREATE TABLE notification_rule (
  event    VARCHAR(20) NOT NULL,
  channel  VARCHAR(20) NOT NULL,
  enabled  BOOLEAN     NOT NULL,
  PRIMARY KEY (event, channel)
);
INSERT INTO notification_rule (event, channel, enabled) VALUES
  ('LEMBRETE',  'DISCORD',  TRUE), ('LEMBRETE',  'WHATSAPP', TRUE),  ('LEMBRETE',  'PUSH', TRUE),
  ('ALERTA',    'DISCORD',  FALSE), ('ALERTA',   'WHATSAPP', TRUE),  ('ALERTA',    'PUSH', TRUE),
  ('APROVACAO', 'DISCORD',  FALSE), ('APROVACAO','WHATSAPP', TRUE),  ('APROVACAO', 'PUSH', TRUE);

CREATE TABLE push_subscription (
  id          BIGSERIAL PRIMARY KEY,
  endpoint    VARCHAR(1000) NOT NULL UNIQUE,
  p256dh      VARCHAR(200)  NOT NULL,
  auth        VARCHAR(100)  NOT NULL,
  label       VARCHAR(120),
  created_at  TIMESTAMPTZ   NOT NULL DEFAULT now()
);
