-- Módulo Métricas (REGRAS.md 22). Só contagens e metadados: nunca texto de mensagem, prompt, resposta ou chave.

-- Uso de IA bruto (7 dias, configurável). owner = dono da chamada: cada usuário só lê as próprias linhas.
CREATE TABLE metrica_ia_uso (
  id          BIGSERIAL PRIMARY KEY,
  owner       VARCHAR(255) NOT NULL CHECK (owner <> '*'),
  provedor    VARCHAR(20)  NOT NULL,
  modelo      VARCHAR(120) NOT NULL DEFAULT '',
  origem      VARCHAR(30)  NOT NULL,
  tokens_in   BIGINT       NOT NULL DEFAULT 0,
  tokens_out  BIGINT       NOT NULL DEFAULT 0,
  latencia_ms BIGINT       NOT NULL DEFAULT 0,
  status      VARCHAR(10)  NOT NULL,                       -- ok | erro | 429 | timeout
  custo_usd   NUMERIC(14,6),                               -- null = sem preço cadastrado
  custo_tipo  VARCHAR(12)  NOT NULL DEFAULT 'sem_preco',   -- estimado | real | eq | sem_preco
  criado_em   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_metrica_ia_uso_owner_data ON metrica_ia_uso(owner, criado_em);

-- Uso de IA agregado por hora (1 ano, configurável): é daqui que saem os gráficos e as tabelas.
CREATE TABLE metrica_ia_hora (
  owner      VARCHAR(255) NOT NULL CHECK (owner <> '*'),
  provedor   VARCHAR(20)  NOT NULL,
  modelo     VARCHAR(120) NOT NULL DEFAULT '',
  origem     VARCHAR(30)  NOT NULL,
  hora       TIMESTAMPTZ  NOT NULL,
  chamadas   BIGINT       NOT NULL DEFAULT 0,
  erros      BIGINT       NOT NULL DEFAULT 0,
  tokens_in  BIGINT       NOT NULL DEFAULT 0,
  tokens_out BIGINT       NOT NULL DEFAULT 0,
  custo_usd  NUMERIC(14,6) NOT NULL DEFAULT 0,
  custo_eq   BOOLEAN      NOT NULL DEFAULT FALSE,
  PRIMARY KEY (owner, provedor, modelo, origem, hora)
);

-- Preço por milhão de tokens, por modelo (prefixo do id). Editável pelo admin; vale para todos.
CREATE TABLE metrica_preco (
  modelo      VARCHAR(120) PRIMARY KEY,
  entrada_mi  NUMERIC(12,4) NOT NULL CHECK (entrada_mi >= 0),
  saida_mi    NUMERIC(12,4) NOT NULL CHECK (saida_mi >= 0)
);

-- Infraestrutura (só admin): amostras brutas (7 dias) e agregados por minuto (30 dias) e por hora (1 ano).
CREATE TABLE metrica_amostra (
  serie VARCHAR(60)       NOT NULL,
  ts    TIMESTAMPTZ       NOT NULL,
  valor DOUBLE PRECISION  NOT NULL
);
CREATE INDEX ix_metrica_amostra ON metrica_amostra(serie, ts);

CREATE TABLE metrica_agregado (
  serie     VARCHAR(60)      NOT NULL,
  nivel     VARCHAR(4)       NOT NULL CHECK (nivel IN ('MIN', 'HORA')),
  bucket    TIMESTAMPTZ      NOT NULL,
  n         BIGINT           NOT NULL,
  soma      DOUBLE PRECISION NOT NULL,
  soma_quad DOUBLE PRECISION NOT NULL,
  maximo    DOUBLE PRECISION NOT NULL,
  PRIMARY KEY (serie, nivel, bucket)
);

-- Anomalias (só admin).
CREATE TABLE metrica_anomalia (
  id            BIGSERIAL PRIMARY KEY,
  serie         VARCHAR(60)      NOT NULL,
  no            VARCHAR(20)      NOT NULL,
  severidade    VARCHAR(10)      NOT NULL,                  -- info | atencao | erro
  estado        VARCHAR(12)      NOT NULL,                  -- aberta | observando | resolvida
  valor         DOUBLE PRECISION NOT NULL,
  esperado      DOUBLE PRECISION,
  razao         DOUBLE PRECISION,
  base          VARCHAR(10)      NOT NULL,                  -- faixa | limite
  causa         VARCHAR(200),
  inicio        TIMESTAMPTZ      NOT NULL DEFAULT now(),
  ultimo_aviso  TIMESTAMPTZ,
  silenciada_ate TIMESTAMPTZ,
  resolvida_em  TIMESTAMPTZ,
  tarefa_id     BIGINT
);
CREATE INDEX ix_metrica_anomalia ON metrica_anomalia(estado, inicio);

-- Parâmetros do módulo (um valor por chave; só admin altera).
CREATE TABLE metrica_config (
  chave VARCHAR(60) PRIMARY KEY,
  valor VARCHAR(100) NOT NULL
);
