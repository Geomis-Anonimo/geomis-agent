-- Integração própria com o Azure DevOps (REST + PAT), exibida como servidor na tela de MCPs. REGRAS.md, seção 12.8.
-- auth_type passa a aceitar também: azure_devops (url = https://dev.azure.com/<org>; o PAT fica em credential_enc).
ALTER TABLE mcp_server
  ADD COLUMN default_project VARCHAR(200);  -- projeto padrão (opcional) usado quando a ferramenta não recebe "projeto"
