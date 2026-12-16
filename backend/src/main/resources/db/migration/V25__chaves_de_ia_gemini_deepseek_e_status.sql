-- Gemini e DeepSeek nunca couberam no CHECK da V12: salvar a chave dava erro 500 ("Erro inesperado").
ALTER TABLE ai_credential DROP CONSTRAINT IF EXISTS ai_credential_provedor_check;
ALTER TABLE ai_credential
  ADD CONSTRAINT ai_credential_provedor_check CHECK (provedor IN ('anthropic', 'openai', 'compat', 'gemini', 'deepseek'));

-- Status do "Testar conexão" (REGRAS.md 19.3): nao_testado | conectado | erro_autenticacao | erro
ALTER TABLE ai_credential ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'nao_testado';
ALTER TABLE ai_credential ADD COLUMN status_msg VARCHAR(300);
ALTER TABLE ai_credential ADD COLUMN testado_em TIMESTAMPTZ;
