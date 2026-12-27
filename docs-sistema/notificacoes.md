## Estado atual
Avisos ao usuário pelos canais WhatsApp, Discord e Push (PWA), ligados por tipo de evento em Configurações → Notificações. Cada usuário tem as próprias regras, webhook e aparelhos.

No push, a notificação mostra o logo colorido do Geomis; na barra de status do Android aparece o ícone pequeno próprio (silhueta branca do logo, `badge-96.png`), o mesmo para todos os tipos de aviso. O painel procura a versão nova do service worker ao ser aberto, sem precisar reinstalar o PWA.

Sininho no painel: todo aviso entregue por push fica guardado, para ler depois. No computador o sininho fica no rodapé da barra lateral, ao lado do botão de tema; no celular, no menu "+", ao lado do tema (o botão "+" também mostra o total de não lidas). A lista mostra título, texto, data e hora, com "Abrir", "Marcar como lida", "Marcar todas como lidas" e "Limpar". Atualiza quando chega um push, ao voltar para o app e a cada minuto.

## Histórico
Corrigido o ícone do push no Android, que aparecia como um quadrado branco na barra de status.
