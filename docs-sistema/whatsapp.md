## Estado atual
Toda mensagem que o agente envia no WhatsApp começa com `[GEOMIS]`. O prefixo antigo `[AGENTE]` continua sendo reconhecido só para ignorar mensagens já enviadas (anti-loop); o agente nunca mais envia com ele. O sistema coloca o prefixo sozinho e o modelo não deve escrevê-lo.

## Regras
- Mensagem do dono no grupo do agente que começa com `[GEOMIS]` ou `[AGENTE]` é ignorada.

## Histórico
Prefixo das mensagens do agente no WhatsApp trocado de [AGENTE] para [GEOMIS].
