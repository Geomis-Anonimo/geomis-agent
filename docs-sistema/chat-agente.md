## Estado atual
O chat mostra erros específicos do provedor de IA como aviso (⚠️) na própria conversa: autenticação da API key (401/403), saldo ou crédito insuficiente (402), limite de requisições (429), modelo indisponível, falha de conexão/timeout e, nos demais casos, o código HTTP com um resumo curto. A chave nunca aparece em mensagem nem em log. O provedor ativo aparece junto do modelo no botão do seletor do chat.

Em Configurações → Chaves de IA, cada chave tem o botão "Testar conexão" (chamada mínima ao provedor) e um status: Conectado, Erro de autenticação, Com erro ou Não testado. O teste roda logo após salvar a chave; a chave fica salva mesmo se o teste falhar. O erro "Erro inesperado" ao salvar a chave do Gemini (e do DeepSeek) foi corrigido: o banco não aceitava esses provedores.

## Histórico
Mensagens claras de erro por provedor, botão e status de teste de conexão das chaves e correção do salvar de Gemini/DeepSeek.

## Limitações conhecidas
Painel de uso por provedor (tokens, custo, requisições, limites) ainda não existe.

## Backlog / ideias
Painel de uso por provedor (tokens, custo, requisições, limites), incluindo o que for viável do Claude Code.
