-- Módulo do agente que o pedido de evolução afeta (opcional; nome de uma subpasta de <pasta de documentação>/projects). REGRAS.md 15.3.
ALTER TABLE evolucao_pedido ADD COLUMN modulo VARCHAR(120);
