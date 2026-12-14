-- MCP com OAuth 2.0 (authorization code + refresh token) e vários cabeçalhos próprios. Ver REGRAS.md, seção 12.6.
-- auth_type passa a aceitar também: headers (vários cabeçalhos) e oauth.

ALTER TABLE mcp_server
  ADD COLUMN header_names             VARCHAR(600),   -- nomes dos cabeçalhos (auth_type = headers); os valores ficam em credential_enc (JSON cifrado)
  ADD COLUMN oauth_client_id_enc      TEXT,           -- AES-256-GCM
  ADD COLUMN oauth_client_secret_enc  TEXT,           -- AES-256-GCM
  ADD COLUMN oauth_scopes             VARCHAR(1000),  -- separados por espaço
  ADD COLUMN oauth_authorize_url      VARCHAR(500),
  ADD COLUMN oauth_token_url          VARCHAR(500),
  ADD COLUMN oauth_tokens_enc         TEXT;           -- JSON {access, refresh, expiresAt} cifrado; só o JDBC grava (renovação concorrente)

-- "state" do fluxo de autorização: uso único, vale 10 minutos. Só o hash do state fica guardado.
-- Some junto com o servidor (e com o usuário, que apaga os MCPs dele).
CREATE TABLE mcp_oauth_state (
  state_hash    VARCHAR(64)  PRIMARY KEY,
  server_id     BIGINT       NOT NULL REFERENCES mcp_server(id) ON DELETE CASCADE,
  owner         VARCHAR(255) NOT NULL,
  verifier_enc  TEXT         NOT NULL,                 -- PKCE, cifrado
  redirect_uri  VARCHAR(500) NOT NULL,
  expires_at    TIMESTAMPTZ  NOT NULL
);
CREATE INDEX ix_mcp_oauth_state_server ON mcp_oauth_state (server_id);
