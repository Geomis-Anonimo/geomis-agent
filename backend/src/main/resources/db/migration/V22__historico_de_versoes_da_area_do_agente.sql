-- Versões anteriores dos arquivos da área "geomis/agente" de Documentos (REGRAS.md 15.3). Só o agente grava a área.
CREATE TABLE doc_versao (
    id         BIGSERIAL PRIMARY KEY,
    owner      VARCHAR(255) NOT NULL CHECK (owner <> '*'),
    path       VARCHAR(500) NOT NULL,
    content    TEXT,
    size_bytes INT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_doc_versao_owner_path ON doc_versao (owner, path, id DESC);
