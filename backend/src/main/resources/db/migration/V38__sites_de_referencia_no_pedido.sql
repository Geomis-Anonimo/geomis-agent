-- Sites de referência escolhidos numa fala do admin no pedido de evolução (REGRAS.md 18.2).
-- JSON: [{"site": "...", "inteiro": true, "arquivos": [{"caminho": "...", "tamanho": 0}]}]. Só nomes e tamanhos, sem conteúdo.
ALTER TABLE evolucao_mensagem ADD COLUMN referencias TEXT;
