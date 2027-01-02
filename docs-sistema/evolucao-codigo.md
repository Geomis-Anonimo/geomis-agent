## Estado atual
Histórico de Evoluções: o botão "Voltar versão" aparece e funciona só no último pedido aprovado. Pedidos aprovados anteriores não podem mais ser revertidos (tela e backend). Se o SSH da VPS não conectar ao subir a homologação, o pipeline só avisa e o pedido fica pronto para aprovar.

Novo pedido: o campo "O que mudar" abre alto (40% da tela), pode ser redimensionado na vertical e mostra o contador de caracteres (limite de 20.000).

Anexos: o pedido novo e cada mensagem aceitam até 10 arquivos .txt ou .md de referência. O conteúdo vai junto com as instruções do agente (a conversa inteira vai até 60 mil caracteres). Texto + arquivos de uma mesma mensagem somam até 50 mil caracteres. O painel mostra só nome e tamanho do arquivo. "Novo pedido a partir deste" não leva os anexos do pedido antigo.

Sites de referência: no pedido novo e em cada mensagem dá para escolher até 10 sites do próprio dono (inteiros ou só alguns arquivos), até 8 MB por rodada. O agente de código os lê em .referencias/sites/<nome>/, só para consulta, com segredos ocultados. A seleção vale para a rodada; a mensagem seguinte já vem com os mesmos sites marcados, e "Novo pedido a partir deste" também (lidos na versão atual). O painel mostra sites, arquivos e tamanhos enviados. Os arquivos passam por uma branch temporária referencias/<pedido>-<rodada> no GitHub, apagada quando a rodada termina; .referencias/ não entra no PR.

## Histórico
Sites do dono podem ser anexados ao pedido como arquivos de referência para o agente de código.

## Limitações conhecidas
Sites de referência não funcionam onde o Evoluções não está configurado (como a homologação).
A branch temporária é apagada ao fim da rodada, mas o GitHub pode manter o conteúdo solto por um tempo.
O workflow ainda não apaga .referencias/ antes de gerar o patch (mudança de workflow é feita à mão).
