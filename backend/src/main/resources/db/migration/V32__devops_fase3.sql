-- Módulo DevOps, fase 3 (REGRAS.md 24): permissões de escrita por cluster e propostas de mudança com aprovação.
-- Nada aqui guarda valor de Secret: o pedido (com os valores) vive só em memória até aplicar ou expirar.

ALTER TABLE k8s_cluster ADD COLUMN escrita_ligada    BOOLEAN       NOT NULL DEFAULT FALSE;
ALTER TABLE k8s_cluster ADD COLUMN escrita_ns        VARCHAR(1000) NOT NULL DEFAULT '';
ALTER TABLE k8s_cluster ADD COLUMN escrita_acoes     VARCHAR(200)  NOT NULL DEFAULT 'reiniciar,escalar,rollback,pausar,deployment,configmap';
ALTER TABLE k8s_cluster ADD COLUMN max_replicas      INT           NOT NULL DEFAULT 10;
ALTER TABLE k8s_cluster ADD COLUMN max_escritas_hora INT           NOT NULL DEFAULT 20;

-- O número usa a mesma sequência das aprovações de ferramentas: "/aprovar-acao <n>" nunca é ambíguo.
CREATE TABLE k8s_proposta (
  id               BIGINT PRIMARY KEY DEFAULT nextval('tool_approval_id_seq'),
  owner            VARCHAR(255) NOT NULL CHECK (owner <> '*'),
  cluster_id       BIGINT       NOT NULL,
  cluster_nome     VARCHAR(60)  NOT NULL,
  ambiente         VARCHAR(10)  NOT NULL,
  acao             VARCHAR(20)  NOT NULL,
  tipo             VARCHAR(20)  NOT NULL,
  namespace        VARCHAR(253) NOT NULL,
  nome             VARCHAR(253) NOT NULL,
  resumo           VARCHAR(500) NOT NULL,
  diff             TEXT         NOT NULL,             -- já mascarado
  diff_hash        VARCHAR(64)  NOT NULL,
  resource_version VARCHAR(40)  NOT NULL,
  caminhos         VARCHAR(2000) NOT NULL DEFAULT '',
  parar            BOOLEAN      NOT NULL DEFAULT FALSE,
  origem           VARCHAR(10)  NOT NULL,             -- painel | chat
  pedida_por       VARCHAR(255) NOT NULL,
  status           VARCHAR(12)  NOT NULL CHECK (status IN ('pendente','aplicando','aplicada','recusada','expirada','conflito','falhou')),
  decidido_por     VARCHAR(255),
  canal            VARCHAR(10),                       -- painel | whatsapp
  criada_em        TIMESTAMPTZ  NOT NULL,
  expira_em        TIMESTAMPTZ  NOT NULL,
  decidida_em      TIMESTAMPTZ,
  rollout          VARCHAR(15),
  rollout_detalhe  VARCHAR(200),
  inverso          TEXT,                              -- pedido que desfaz (nunca para Secret nem valor sensível)
  desfaz_id        BIGINT,
  detalhe          VARCHAR(300)
);
CREATE INDEX ix_k8s_proposta_dono ON k8s_proposta (owner, criada_em DESC);
-- uma proposta em aberto por recurso
CREATE UNIQUE INDEX ux_k8s_proposta_aberta ON k8s_proposta (owner, cluster_id, tipo, namespace, nome) WHERE status IN ('pendente','aplicando');
