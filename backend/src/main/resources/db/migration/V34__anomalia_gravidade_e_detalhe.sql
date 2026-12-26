-- Métricas (REGRAS.md 22): gravidade crítico/aviso no lugar de informação/atenção/erro e dados para o detalhe da anomalia.
ALTER TABLE metrica_anomalia
  ADD COLUMN faixa_min   DOUBLE PRECISION,
  ADD COLUMN faixa_max   DOUBLE PRECISION,
  ADD COLUMN datas       INTEGER,
  ADD COLUMN base_fraca  BOOLEAN NOT NULL DEFAULT FALSE,
  ADD COLUMN feriado     BOOLEAN NOT NULL DEFAULT FALSE,
  ADD COLUMN parada      BOOLEAN NOT NULL DEFAULT FALSE,
  ADD COLUMN resumido_em TIMESTAMPTZ;

UPDATE metrica_anomalia SET severidade = CASE WHEN base = 'limite' OR (severidade = 'erro' AND no IN ('banco', 'api')) THEN 'critico' ELSE 'aviso' END;
-- as antigas não entram no primeiro resumo de avisos
UPDATE metrica_anomalia SET resumido_em = inicio;
