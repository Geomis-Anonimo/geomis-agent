## Estado atual
Módulo **Notícias** (barra lateral com contador de não lidas, Mesa e grade de módulos do celular). Uma busca por dia traz notícias de feeds RSS/Atom cadastrados e mostra tudo numa página de leitura, **sem IA** em nenhuma parte (sem resumo, tradução ou classificação por modelo). O foco inicial é TI, mas é genérico: o dono cadastra fontes e categorias de qualquer assunto, como cinema.

Lista geral: fontes, categorias, palavras-chave, ajustes e notícias são iguais para todos; só o admin altera fontes, categorias, palavras e ajustes. Lida/não lida e favorita (estrela) são de cada usuário. Vêm criadas as categorias Segurança, Brasil, Mundo, Nuvem e dev, Linguagens e Cinema (sem fontes) e 16 fontes iniciais (The Hacker News, Krebs on Security, BleepingComputer, Tecnoblog, Canaltech, Hacker News, TechCrunch, The Verge, Google Cloud Blog, GitHub Blog, Node.js, PHP, Inside Java, Go, Spring, Rust), editáveis. Ao cadastrar uma fonte, o feed é testado na hora e a tela mostra quantos itens achou ou o erro.

Busca: todo dia às 06:00 (America/Sao_Paulo; horário, liga/desliga e dias de guarda em Ajustes) e no botão "Atualizar agora". Uma fonte com erro não interrompe as outras: o estado (ok, sem itens, bloqueado em 403, limitado em 429, erro) e o motivo aparecem na tela. Guarda 30 dias (configurável); favoritas nunca são apagadas. Por notícia fica só título, resumo curto (texto limpo, até 300 caracteres), link original, fonte, categoria, idioma (PT/EN, só selo) e data; o clique abre o site original. Sem duplicadas (guid do item ou link normalizado).

Segurança da busca: só http/https; IP conferido depois do DNS e a cada redirecionamento (localhost, faixas privadas, link-local e metadados de nuvem são recusados); no máximo 5 redirecionamentos, 15 s por fonte e 3 MB por feed; User-Agent `GeomisNoticias/1.0`; 403/429 sem nova tentativa no ciclo; XML tratado como não confiável (DOCTYPE/entidades recusados) e HTML do feed nunca é mostrado na página.

Leitura (visual da referência): título, seletor Todas / Não lidas / Favoritas, "Atualizado hoje 06:00 · N de M fontes" e os botões "Marcar todas como lidas", "Atualizar agora" e "Ajustes" no topo; chips de categoria com contagem e "+ categoria", seletor PT+EN / PT / EN; uma lista única agrupada por dia (Hoje, Ontem) com bolinha de não lida, estrela, selos de categoria, idioma e "palavra: X" (destaque na lateral quando bate palavra-chave); coluna com "Suas palavras-chave" (pílulas com contagem) e o estado das fontes, com aviso quando alguma está bloqueada ou com erro. Ajustes: busca diária, categorias, avisos no WhatsApp (com prévia) e tabela de fontes.

Avisos por palavra-chave: cada palavra tem uma categoria ou "todas", vale para título e resumo (palavra inteira, sem diferenciar maiúsculas e acentos). Padrão "uma mensagem por busca" (`• [palavra] título — fonte`), com a opção "uma mensagem por notícia"; a mesma notícia nunca é avisada duas vezes e, sem resultado, nada é enviado. O aviso sai pelo evento novo **Notícias** em Configurações → Notificações (padrão só WhatsApp), para cada admin.

Chat: o Geomis ganhou `listar_noticias` (período, categoria, palavra, fonte e idioma; no máximo 10 itens com título, fonte, hora, idioma e link; consulta só o banco, nunca a internet na hora) e `favoritar_noticia`.

## Histórico
Tela de leitura ajustada ao padrão visual da referência, mantendo "Marcar todas como lidas".
## O que faz hoje
Busca feeds RSS/Atom uma vez por dia, guarda título, resumo curto e link, mostra numa página de leitura, avisa no WhatsApp quando uma notícia nova bate com uma palavra-chave e responde pelo chat "notícias de hoje sobre java e CVE".

## Regras
Lista geral (só o admin altera fontes, categorias, palavras e ajustes); lida e favorita por usuário. Sem IA, sem texto completo, sem busca na internet pelo chat. Segurança da busca: http/https, IP conferido depois do DNS e a cada redirecionamento, 5 redirecionamentos, 15 s, 3 MB, XML sem entidades, resumo sem HTML. Guarda 30 dias, favoritas ficam. Aviso: mesma notícia nunca duas vezes, sem resultado não envia. Detalhes em docs/noticias-regras.md e REGRAS.md seção 23.

## Limitações conhecidas
Só RSS 2.0, RSS 1.0 e Atom (site sem feed não entra). Palavra-chave por palavra inteira (não casa plural). Idioma é só um selo, sem tradução. Palavras-chave e avisos são do admin (não há por usuário). Feed com DOCTYPE é recusado por segurança. Site que devolve 403 fica "bloqueado". Lista mostra as 200 mais recentes do filtro. Janela curta de DNS rebinding entre a checagem do IP e a conexão. A conferência visual com a referência e o teste ponta a ponta são do dono, na homologação.

## Backlog / ideias
Fixar o IP resolvido na conexão para fechar a janela de DNS rebinding
Paginação da lista e busca de texto na página
Palavras-chave por usuário
Importar e exportar fontes (OPML)
