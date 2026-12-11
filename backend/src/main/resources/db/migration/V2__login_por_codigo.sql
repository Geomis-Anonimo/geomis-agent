-- Login sem senha: código de 6 dígitos por e-mail + sessões revogáveis.
-- Quem pode entrar vem da variável ALLOWED_EMAILS, não do banco.
DROP TABLE IF EXISTS app_user;

CREATE TABLE login_code (
  id          BIGSERIAL PRIMARY KEY,
  email       VARCHAR(255) NOT NULL,
  code_hash   VARCHAR(128) NOT NULL,      -- HMAC-SHA256 do código; o código em si nunca é gravado
  attempts    INT          NOT NULL DEFAULT 0,
  expires_at  TIMESTAMPTZ  NOT NULL,
  used_at     TIMESTAMPTZ,
  created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_login_code_email ON login_code(email, created_at DESC);

-- Cada login gera uma sessão; o JWT carrega o id (jti). Logout ou "sair de todos" revoga.
CREATE TABLE auth_session (
  jti          VARCHAR(64)  PRIMARY KEY,
  email        VARCHAR(255) NOT NULL,
  user_agent   VARCHAR(255),
  created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
  expires_at   TIMESTAMPTZ  NOT NULL,
  revoked_at   TIMESTAMPTZ
);
CREATE INDEX ix_auth_session_email ON auth_session(email);
