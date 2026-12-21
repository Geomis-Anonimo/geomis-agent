-- Módulo DevOps, fase 2 (REGRAS.md 24): mais tipos de leitura, Secrets (listar e revelar, desligados por padrão) e janela de conexão.
-- Nada aqui guarda valor de Secret: só quais namespaces podem ser listados e se a revelação está permitida.

ALTER TABLE k8s_cluster ALTER COLUMN tipos TYPE VARCHAR(400);

ALTER TABLE k8s_cluster ADD COLUMN janela_ativa    BOOLEAN     NOT NULL DEFAULT FALSE;           -- false = sempre ligado
ALTER TABLE k8s_cluster ADD COLUMN janela_dias     VARCHAR(20) NOT NULL DEFAULT '1,2,3,4,5,6,7'; -- 1 = segunda ... 7 = domingo
ALTER TABLE k8s_cluster ADD COLUMN janela_inicio   VARCHAR(5)  NOT NULL DEFAULT '06:00';
ALTER TABLE k8s_cluster ADD COLUMN janela_fim      VARCHAR(5)  NOT NULL DEFAULT '22:00';
ALTER TABLE k8s_cluster ADD COLUMN janela_fuso     VARCHAR(40) NOT NULL DEFAULT 'America/Sao_Paulo';

ALTER TABLE k8s_cluster ADD COLUMN secrets_ns      VARCHAR(1000) NOT NULL DEFAULT '';            -- namespaces de onde listar Secrets (vazio = nenhum)
ALTER TABLE k8s_cluster ADD COLUMN secrets_revelar BOOLEAN     NOT NULL DEFAULT FALSE;           -- permitir revelar valores (sempre com senha)

