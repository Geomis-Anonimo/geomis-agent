-- Senha de acesso, além do código por e-mail (REGRAS.md 10.4).
-- hash = BCrypt. trocar = precisa trocar no próximo acesso (senha inicial do admin ou temporária dada pelo admin).
-- Admin sem senha recebe a inicial na subida do backend (SenhaService.semearAdmins), com troca obrigatória.
CREATE TABLE user_password (
  email          VARCHAR(255) PRIMARY KEY,
  hash           VARCHAR(100) NOT NULL,
  trocar         BOOLEAN      NOT NULL DEFAULT true,
  atualizada_em  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
