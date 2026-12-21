-- Arquivos de texto (.txt/.md) anexados a uma fala do admin no pedido de evolução (REGRAS.md 18.2).
-- JSON: [{"nome": "...", "conteudo": "..."}]. Vão junto com as instruções da rodada; o painel só mostra nome e tamanho.
ALTER TABLE evolucao_mensagem ADD COLUMN anexos TEXT;
