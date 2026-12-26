## Estado atual
Comandos do WhatsApp começam com "/" e são tratados pelo backend, sem IA e sem gastar tokens. Valem nos chats onde o dono usa o agente.

Conversa: /reiniciar-conversa (novo assunto, sem apagar), /listar-conversas e /continuar-conversa <número>, /arquivar-conversa (arquiva a conversa atual; recupera no painel), /excluir-conversa confirmar (exclusão definitiva da conversa e das mensagens; dos registros de ferramentas e aprovações ficam só os metadados).

Modelo: /definir-modelo, /definir-esforco e /ver-modelo.

Monitoramentos, tarefas e lembretes: /criar-monitoramento, /listar-monitoramentos, /remover-monitoramento, /criar-tarefa, /listar-tarefas, /mover-tarefa, /remover-tarefa, /criar-lembrete, /listar-lembretes e /remover-lembrete.

Aprovações: /listar-acoes, /aprovar-acao e /recusar-acao. Outros: /definir-grupo-agente e /ajuda-agente (lista todos). Comando digitado errado recebe a sugestão "você quis dizer".

## Histórico
Novo comando /arquivar-conversa; /excluir-conversa mantém dos registros de ferramentas e aprovações só os metadados.

## Regras
Só o dono usa. Conversa arquivada sai dos Recentes e de /listar-conversas; se for a conversa própria do chat, volta quando o dono manda nova mensagem nela.
