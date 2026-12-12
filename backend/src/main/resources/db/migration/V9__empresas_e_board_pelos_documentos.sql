-- Board de Tarefas espelha a árvore de Documentos (REGRAS.md, seção 14.2):
-- pasta da raiz = empresa; subpasta da empresa = time (squad); <empresa>/<time>/projects/<projeto> = projeto.
-- "pasta" liga o registro à pasta de origem; NULL = criado na mão (não é mexido pela sincronização).
-- "pasta_ausente": a pasta sumiu e a sincronização arquivou; se a pasta voltar, desarquiva.

CREATE TABLE empresa (
  id            BIGSERIAL PRIMARY KEY,
  slug          VARCHAR(60)  NOT NULL UNIQUE,
  nome          VARCHAR(120) NOT NULL,
  pasta         VARCHAR(500) NOT NULL UNIQUE,
  arquivado     BOOLEAN      NOT NULL DEFAULT FALSE,
  pasta_ausente BOOLEAN      NOT NULL DEFAULT FALSE
);

ALTER TABLE squad
  ADD COLUMN empresa_id    BIGINT REFERENCES empresa(id),
  ADD COLUMN pasta         VARCHAR(500) UNIQUE,
  ADD COLUMN pasta_ausente BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE projeto
  ADD COLUMN pasta         VARCHAR(500) UNIQUE,
  ADD COLUMN pasta_ausente BOOLEAN NOT NULL DEFAULT FALSE;
