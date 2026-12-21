-- Módulo DevOps, fase 1 (REGRAS.md 24): clusters Kubernetes lidos por uma Ponte que conecta de dentro da rede do cluster.
-- O Geomis nunca se conecta ao cluster. O token da Ponte fica só como hash (SHA-256 de um token aleatório de 256 bits).

CREATE TABLE k8s_cluster (
  id              BIGSERIAL PRIMARY KEY,
  owner           VARCHAR(255) NOT NULL CHECK (owner <> '*'),
  nome            VARCHAR(60)  NOT NULL,
  ambiente        VARCHAR(10)  NOT NULL CHECK (ambiente IN ('prod','hml','dev','outro')),
  descricao       VARCHAR(300) NOT NULL DEFAULT '',
  namespaces      VARCHAR(1000) NOT NULL DEFAULT '',          -- vazio = todos, menos os de sistema
  tipos           VARCHAR(200) NOT NULL DEFAULT 'nodes,pods,deployments,events,namespaces',
  ips             VARCHAR(500) NOT NULL DEFAULT '',           -- vazio = qualquer origem; senão só estes IPs
  token_hash      VARCHAR(64),                                -- null = sem token (revogado ou ainda não gerado)
  token_fim       VARCHAR(8),                                 -- últimos caracteres, só para o painel reconhecer
  revogado        BOOLEAN      NOT NULL DEFAULT FALSE,
  padrao          BOOLEAN      NOT NULL DEFAULT FALSE,
  ultima_conexao  TIMESTAMPTZ,
  ping_ms         INT,
  criado_em       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_k8s_cluster_nome ON k8s_cluster (owner, lower(nome));
CREATE UNIQUE INDEX ux_k8s_cluster_token ON k8s_cluster (token_hash) WHERE token_hash IS NOT NULL;

-- Auditoria no Geomis: quem, quando, qual cluster e o quê. Nunca guarda token, log de pod nem conteúdo de recurso.
CREATE TABLE k8s_auditoria (
  id           BIGSERIAL PRIMARY KEY,
  owner        VARCHAR(255) NOT NULL,
  cluster_id   BIGINT,
  cluster_nome VARCHAR(60),
  quem         VARCHAR(255) NOT NULL,
  origem       VARCHAR(10)  NOT NULL,                         -- painel | chat | ponte
  acao         VARCHAR(40)  NOT NULL,
  detalhe      VARCHAR(300) NOT NULL DEFAULT '',
  em           TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_k8s_auditoria_cluster ON k8s_auditoria (owner, cluster_id, em DESC);
