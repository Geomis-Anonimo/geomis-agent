-- Histórico local dos arquivos de site (REGRAS.md 15.2): o conteúdo anterior a cada gravação, até 20 por arquivo.
-- Sem coluna de dono, como site_file: o acesso é sempre pelo site (que é filtrado por dono) e sai junto com ele.
CREATE TABLE site_file_versao (
  id         BIGSERIAL    PRIMARY KEY,
  site_id    BIGINT       NOT NULL REFERENCES site(id) ON DELETE CASCADE,
  path       VARCHAR(200) NOT NULL,
  content    TEXT         NOT NULL,
  created_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_site_file_versao_arquivo ON site_file_versao (site_id, path, id DESC);
