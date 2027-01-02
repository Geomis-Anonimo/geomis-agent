## Estado atual
Sites estáticos (HTML, CSS, JS, JSON, SVG, texto), um subdomínio por site, guardados no Postgres. Até 200 arquivos por site, 512 KB por arquivo e 8 MB por site. Acesso (só eu, senha ou público) decidido só pelo dono no painel.

Ferramentas do agente: listar_sites, criar_site, listar_arquivos_site, ler_arquivo_site (em partes de até 18.000 caracteres, com inicio e tamanho), buscar_no_site (texto exato em um arquivo ou no site todo, com posição e contexto), salvar_arquivo_site (avisa se o arquivo encolher mais de 30%), editar_arquivo_site (trocas exatas, várias por chamada, tudo ou nada; cada trecho precisa aparecer exatamente uma vez), versoes_arquivo_site, restaurar_arquivo_site (pergunta antes), apagar_arquivo_site (pergunta antes) e salvar_versao_site (commit na branch de sites; exige GitHub configurado).

Histórico local: o conteúdo anterior de cada arquivo é guardado antes de toda mudança (agente ou painel, inclusive ao apagar), até 20 versões por arquivo, sem depender do GitHub. No painel de Sites, com o arquivo aberto, o botão "Versões" lista e restaura.

Referência para o agente de código: o dono pode anexar um site (inteiro ou alguns arquivos) a um pedido no Evoluções. É só leitura, com segredos ocultados; o agente de código não cria, altera nem apaga arquivos de site.

## Histórico
Arquivos de site podem ser usados como referência em pedidos do Evoluções.

## Limitações conhecidas
A busca é exata (diferencia maiúsculas, acentos e espaços), sem expressão regular, e mostra no máximo 50 ocorrências.
Trecho que contém um segredo (o agente vê <secret_N>) não pode ser usado em editar_arquivo_site: é preciso escolher um trecho vizinho sem o segredo.
As versões não contam no limite de 8 MB do site; arquivo apagado mantém as versões, mas só o agente as lista (o painel só mostra as do arquivo aberto).
O painel não mostra o conteúdo nem a diferença de uma versão antes de restaurar.
Salvar pelo painel um arquivo aberto antes de o agente editá-lo sobrescreve a edição do agente (dá para recuperar em Versões).

## Backlog / ideias
Ver o conteúdo e a diferença de uma versão no painel antes de restaurar.
Listar no painel os arquivos apagados que ainda têm versões.
Avisar no painel quando o arquivo aberto mudou desde que foi carregado.
