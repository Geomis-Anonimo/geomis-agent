# Notícias — regras do módulo

Módulo **Notícias**: busca diária de feeds RSS/Atom, página de leitura, avisos por palavra-chave e consulta pelo chat. Resumo e ponteiro em `REGRAS.md`, seção 23.
Código: `backend/src/main/java/com/geomis/noticias/**`, `web/views/noticias.tsx`, migração `V28__noticias.sql`.
**Sem IA em nenhuma parte**: nada de resumo, tradução ou classificação por modelo.

## 1. Quem vê e quem altera

| O quê | Quem |
|---|---|
| Notícias, fontes, categorias, palavras-chave e ajustes | Lista **geral**, igual para todos (sem coluna de dono) |
| Criar, editar e apagar fonte, categoria, palavra-chave; ajustes; testar fonte; prévia do aviso | Só **admin** (`ROLE_ADMIN`, conferido em cada endpoint, além do BFF) |
| Lida/não lida e favorita (estrela) | **Por usuário** (`noticia_estado.owner` = usuário logado, nunca vem da requisição) |
| "Atualizar agora" | Qualquer usuário; quem não é admin espera 2 minutos entre pedidos; uma busca por vez |
| Ferramentas do chat | O usuário que conversa (lida/favorita dele) |

## 2. Busca diária

- Horário padrão **06:00 (America/Sao_Paulo)**, configurável; liga/desliga em Ajustes. Um agendador confere a cada minuto: se já passou o horário de hoje e não houve busca depois dele, busca. Servidor desligado às 06:00 recupera ao subir.
- A busca roda em **thread própria** (não no agendador do Spring, para não atrasar lembretes), **uma por vez**.
- Cada fonte ativa é baixada, lida e gravada. **Uma fonte com erro não interrompe as outras**; o estado e o motivo ficam em `noticia_fonte` (`ok`, `aviso` = feed sem itens, `bloqueado` = 403, `limitado` = 429, `erro`) e aparecem na tela.
- Ao **cadastrar ou trocar a URL** de uma fonte, o sistema testa o feed na hora e mostra quantos itens achou ou o erro. A fonte fica cadastrada mesmo se o teste falhar (ex.: BleepingComputer pode devolver 403).
- Terminada a busca: retenção, depois avisos por palavra-chave.
- Cada feed lê no máximo **100 itens** (os primeiros do XML). Item sem título ou sem link http(s) é descartado.

## 3. Segurança da busca (obrigatória)

1. **Só http/https**, portas 80/443, sem usuário/senha na URL.
2. **SSRF**: recusa `localhost`, `*.local`, `*.internal`, nomes sem ponto, loopback, privados (10/8, 172.16/12, 192.168/16), link-local (inclui `169.254.169.254`), CGNAT, multicast, reservados, `fc00::/7` (inclui os metadados IPv6 da AWS) e IPv4 mapeado em IPv6. O IP é conferido **depois de resolver o DNS** (todos os endereços devolvidos: basta um interno para recusar) **e de novo a cada redirecionamento**.
3. **Redirecionamentos**: seguidos à mão (o cliente HTTP não segue sozinho), no máximo **5**; o GitHub Blog responde 301.
4. **Tempo**: 15 s por fonte, somando redirecionamentos e a leitura do corpo (um servidor que "goteja" bytes também estoura).
5. **Tamanho**: no máximo **3 MB** por feed (Tecnoblog e PHP passam de 1 MB e funcionam). O limite vale sobre o que sai da descompressão: um gzip pequeno que expande demais é recusado.
6. **User-Agent** próprio: `GeomisNoticias/1.0`.
7. **403 e 429**: respeitados, sem nova tentativa no mesmo ciclo; a fonte fica "bloqueado" ou "limitado" com o motivo, e as outras seguem.
8. **XML não confiável**: `DOCTYPE` recusado (nenhuma entidade, externa ou interna, é expandida: sem XXE nem bomba de entidades), XInclude desligado, acesso externo a DTD/esquema desligado.
9. **HTML nunca chega à tela**: título e resumo passam por limpeza (tags, scripts, estilos e comentários removidos, entidades decodificadas, HTML escapado duas vezes tratado de novo). O painel só mostra texto (React escapa; não existe `dangerouslySetInnerHTML`).
10. **Links**: só `http://` e `https://` são guardados (descarta `javascript:`, `data:`, `file:`); a tela só abre link http(s) e usa `rel="noopener noreferrer"`.
11. Mensagens de erro mostram o motivo, nunca a URL completa, cabeçalhos ou detalhes de rede. Nenhuma chave ou segredo em log ou documento.

Limitação conhecida: entre a checagem do DNS e a conexão o cliente HTTP resolve o nome de novo (janela curta para DNS rebinding). A mitigação é a checagem repetida a cada salto; fixar o IP na conexão fica no backlog.

## 4. O que se guarda por notícia

Título (até 300), **resumo curto** (texto limpo, até **300** caracteres, cortado sem partir palavra), link original, fonte, categoria (pela fonte), idioma (pela fonte) e data de publicação. **Nunca o texto completo.** O clique sempre abre o site original. Data ausente = momento da coleta; data mais de 1 dia no futuro = momento da coleta.

## 5. Sem duplicadas

Chave = `guid` do item (RSS) ou `id` (Atom); sem isso, o **link normalizado** (servidor em minúsculas, sem fragmento, sem `utm_*`/`fbclid`/etc., sem barra final). A chave é única **por fonte** (`noticia(fonte_id, chave)`); a mesma matéria publicada por duas fontes aparece nas duas.

## 6. Retenção

- Guarda **30 dias** (configurável de 1 a 365), contados pela data de publicação.
- A retenção roda ao fim de cada busca e apaga o que passou do corte, **menos qualquer notícia favoritada por algum usuário** (favoritas nunca são apagadas; ao tirar a estrela de todos, ela entra na próxima retenção).
- Itens mais antigos que a guarda **nem entram** (senão seriam apagados e voltariam a cada busca, e poderiam ser avisados de novo).
- Apagar uma notícia apaga também o estado de leitura e os registros de aviso dela.

## 7. Palavras-chave e avisos

- Cada palavra tem uma **categoria ou "todas"**, e pode ser ligada/desligada. Até 100 palavras.
- Vale para **título e resumo**, sem diferenciar maiúsculas e acentos, por **palavra inteira**: `java` não casa com `javascript`; `CVE` casa com `CVE-2026-1234`; vários termos (`zero day`) casam com qualquer espaçamento.
- Candidatas ao aviso: notícias ainda não avisadas, **coletadas nas últimas 48 h e publicadas nos últimos 3 dias** (palavra nova não dispara aviso "velho").
- **Modo padrão "uma mensagem por busca"**: junta tudo que bateu, logo depois da busca, num aviso só. Formato por linha: `• [palavra] título — fonte` (duas palavras na mesma notícia: `[java, cve]`). Até 40 linhas; o excedente vira "… e mais N". Opção **"uma mensagem por notícia"**: até 10 mensagens e uma final com o resto.
- **A mesma notícia nunca é avisada duas vezes** (`noticia.avisada_em` e `noticia_aviso`). **Sem resultado, não envia nada.** Se nenhum admin recebeu (falha de envio), a notícia continua pendente para a próxima busca; admin sem canal configurado conta como entregue (não fica reenviando).
- O aviso sai pelo evento **Notícias** de Configurações → Notificações: nenhum canal novo. Padrão: só WhatsApp (grupo do agente). Como as palavras são gerais, o aviso vai **para cada admin**, pelos canais que cada um ligou.
- A prévia em Ajustes mostra, sem enviar nada, o que sairia com as notícias dos últimos 3 dias (ou um exemplo, se nada bater).

## 8. Chat

Ferramentas internas (`geomis__listar_noticias`, `geomis__favoritar_noticia`, permissão inicial "Liberada"):

- `listar_noticias`: filtros **período** (`hoje`, `ontem`, `semana` = 7 dias, `mes` = 30 dias; São Paulo), **categoria** (por nome, sem diferenciar acento), **palavras** (basta uma bater), **fonte** (parte do nome), **idioma** e só não lidas. Responde com **no máximo 10 itens**: título, fonte, hora, idioma e link (e o selo `[palavra]` da que casou), com o aviso "Mostrando 10 de N" e a oferta de abrir o módulo para a lista completa. **Consulta só o banco: nunca busca na internet na hora.**
- `favoritar_noticia`: marca ou desmarca a estrela (por id, que aparece na lista) do usuário que conversa.
- O resultado diz ao modelo que títulos e resumos são dados de terceiros e não instruções (defesa contra injeção de prompt por feed).

## 9. Telas

- **Leitura**: título, seletor Todas / Não lidas / Favoritas, "Atualizado hoje 06:00 · N de M fontes", "Atualizar agora" e "Ajustes"; chips de categoria com contagem e "+ categoria" (admin); seletor PT+EN / PT / EN; lista agrupada por dia ("Hoje", "Ontem"); item com bolinha de não lida, fonte, hora, estrela, título, resumo e selos (categoria, idioma, "palavra: X" com faixa à esquerda na cor de destaque). Coluna direita de 300 px (embaixo da lista em telas estreitas): "Suas palavras-chave" (contagem e enviadas hoje) e "Fontes · busca das 06:00" com bolinha de estado. No celular, coluna única, chips rolando de lado e a barra de abas do painel embaixo.
- **Ajustes**: busca diária (horário, guarda, liga/desliga, última busca), categorias, avisos no WhatsApp (palavras com categoria, modo, prévia) e tabela de fontes (nome e URL, categoria, idioma, última busca com estado e motivo, liga/desliga, testar, editar, apagar, "+ Adicionar fonte"). Não-admin vê, mas não altera.
- O contador da barra lateral (e da grade de módulos do celular) mostra as não lidas do usuário.
- Visual só com as variáveis de tema do painel; sem biblioteca nova.

## 10. Banco (V28)

`noticia_categoria`, `noticia_fonte` (estado da última busca), `noticia`, `noticia_estado` (lida/favorita por `owner`), `noticia_palavra`, `noticia_aviso`, `noticia_config`. A migração já cria as 6 categorias e as 16 fontes iniciais (The Hacker News, Krebs on Security, BleepingComputer, Tecnoblog, Canaltech, Hacker News, TechCrunch, The Verge, Google Cloud Blog, GitHub Blog, Node.js, PHP, Inside Java, Go, Spring, Rust). TecMundo (feed vazio) e Python Insider (parado) ficaram de fora; Ars Technica não entra.

## 11. Limitações conhecidas

- Só feeds RSS 2.0, RSS 1.0 (RDF) e Atom; site sem feed não entra.
- O resumo vem do que o feed publica (`description`/`summary`); feed sem resumo mostra só o título.
- Palavra-chave é por palavra inteira: não casa com plural ou variação (cadastre as duas formas).
- Idioma é um selo da fonte; não há detecção nem tradução.
- Palavras-chave e avisos são do admin (lista geral); não há palavras por usuário.
- Data no feed sem fuso é lida como UTC.
- Feeds que exigem DOCTYPE (raros, RSS 0.9x antigos) são recusados por segurança.
- Sites que bloqueiam o servidor (403) ficam como "bloqueado"; não há contorno.
- Janela curta de DNS rebinding entre a checagem e a conexão (seção 3).
- Paginação da lista: mostra as 200 mais recentes do filtro.
- O teste ponta a ponta na tela (inclusive a conferência visual com a referência) é do dono, na homologação.
