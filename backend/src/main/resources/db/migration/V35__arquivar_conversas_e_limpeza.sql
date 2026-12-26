-- Retenção de dados e arquivamento de conversas (REGRAS.md 11.1 e 25).

-- Arquivar = soft delete: a conversa sai dos Recentes e continua inteira. Null = ativa.
-- Não há conversa excluída "por soft delete" para converter: até aqui o "Apagar" já excluía de vez.
ALTER TABLE agent_conversation ADD COLUMN archived_at TIMESTAMPTZ;
CREATE INDEX ix_agent_conversation_arquivada ON agent_conversation (owner, archived_at DESC) WHERE archived_at IS NOT NULL;

-- Conversa em que o anexo ou a imagem foi enviado: a exclusão definitiva da conversa leva junto.
ALTER TABLE agent_attachment ADD COLUMN conversation_id VARCHAR(80);
ALTER TABLE agent_image ADD COLUMN conversation_id VARCHAR(80);
CREATE INDEX agent_attachment_conversation ON agent_attachment (conversation_id);
CREATE INDEX agent_image_conversation ON agent_image (conversation_id);

-- Ajustes do job de limpeza (global, só admin). Sem linha, vale o padrão do código (dry-run ligado).
CREATE TABLE limpeza_config (
  chave VARCHAR(60)  PRIMARY KEY,
  valor VARCHAR(100) NOT NULL
);

-- Execuções do job: só contagens. fim nulo = caiu no meio (a próxima verificação refaz).
CREATE TABLE limpeza_rodada (
  id        BIGSERIAL    PRIMARY KEY,
  origem    VARCHAR(10)  NOT NULL,                 -- agendada | manual
  simulado  BOOLEAN      NOT NULL,
  inicio    TIMESTAMPTZ  NOT NULL,
  fim       TIMESTAMPTZ
);
CREATE INDEX ix_limpeza_rodada_inicio ON limpeza_rodada (inicio DESC);

CREATE TABLE limpeza_execucao (
  id         BIGSERIAL    PRIMARY KEY,
  rodada_id  BIGINT       NOT NULL REFERENCES limpeza_rodada (id) ON DELETE CASCADE,
  item       VARCHAR(60)  NOT NULL,
  linhas     BIGINT       NOT NULL,
  duracao_ms BIGINT       NOT NULL,
  erro       VARCHAR(120)
);
CREATE INDEX ix_limpeza_execucao_rodada ON limpeza_execucao (rodada_id);

-- Métricas passam a ter teto de 180 dias (e a base de 4 semanas e a média diária precisam de pelo menos 60).
UPDATE metrica_config SET valor = '180' WHERE chave = 'ret_hora_dias' AND valor::numeric > 180;
UPDATE metrica_config SET valor = '60'  WHERE chave = 'ret_hora_dias' AND valor::numeric < 60;
UPDATE metrica_config SET valor = '180' WHERE chave = 'ret_min_dias'  AND valor::numeric > 180;
