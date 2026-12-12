-- Sugestões dos usuários (REGRAS.md 20) e cofre de segredos das conversas (REGRAS.md 21).

-- Sugestões: sem @TenantId de propósito, porque o admin lê as de todos. Quem escreve só vê as próprias
-- (filtro no serviço).
CREATE TABLE sugestao (
  id         BIGSERIAL    PRIMARY KEY,
  autor      VARCHAR(255) NOT NULL,
  texto      TEXT         NOT NULL CHECK (char_length(texto) BETWEEN 1 AND 4000),
  criada_em  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_sugestao_autor ON sugestao (autor, criada_em DESC);
CREATE INDEX ix_sugestao_criada ON sugestao (criada_em DESC);

-- Cofre: cada segredo detectado numa conversa vira <secret_N> antes de sair para o provedor de IA.
-- valor é cifrado (AES-GCM, AAD = conversa + número); hash = HMAC-SHA256 do valor, para reaproveitar o mesmo número.
-- É da conversa, não de um usuário: numa conversa compartilhada todos usam a mesma numeração.
CREATE TABLE secret_vault (
  conversation_id VARCHAR(80)  NOT NULL REFERENCES agent_conversation (conversation_id) ON DELETE CASCADE,
  numero          INT          NOT NULL CHECK (numero > 0),
  hash            CHAR(64)     NOT NULL,
  valor           TEXT         NOT NULL,
  criado_em       TIMESTAMPTZ  NOT NULL DEFAULT now(),
  PRIMARY KEY (conversation_id, numero),
  UNIQUE (conversation_id, hash)
);
