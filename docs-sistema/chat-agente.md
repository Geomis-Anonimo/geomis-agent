## Estado atual
O chat mostra erros específicos do provedor de IA como aviso (⚠️) na própria conversa: autenticação da API key (401/403), saldo ou crédito insuficiente (402), limite de requisições (429), modelo indisponível, falha de conexão/timeout e, nos demais casos, o código HTTP com um resumo curto. A chave nunca aparece em mensagem nem em log. O provedor ativo aparece junto do modelo no botão do seletor do chat.

Em Configurações → Chaves de IA, cada chave tem o botão "Testar conexão" (chamada mínima ao provedor) e um status: Conectado, Erro de autenticação, Com erro ou Não testado. O teste roda logo após salvar a chave; a chave fica salva mesmo se o teste falhar. O erro "Erro inesperado" ao salvar a chave do Gemini (e do DeepSeek) foi corrigido: o banco não aceitava esses provedores.

Gemini: o chat usa o endpoint compatível com a OpenAI, em stream. O esquema das ferramentas é simplificado só para o Gemini (sem `additionalProperties`, limites, `anyOf`, `type` com `null`; ferramenta sem parâmetros vai sem `parameters`), no máximo 128 ferramentas por pedido (as do Geomis antes das de MCP), a assinatura de pensamento da chamada de ferramenta volta no turno seguinte e o limite de saída é de 16000 tokens (o raciocínio conta na saída). Quando a conexão com o provedor falha, o aviso traz o motivo curto entre parênteses (DNS, saída de rede bloqueada, tempo esgotado, redirecionamento recusado ou conexão interrompida), no chat e no "Testar conexão". O chat nunca fica em branco: sem texto, sem ferramenta e sem erro, aparece "⚠️ O provedor Google (Gemini) não retornou resposta (motivo: …)"; erro dentro do stream também vira aviso ⚠️. O "Testar conexão" do Gemini lista os modelos e gera 1 token no modelo usado no chat: "Conectado" significa que o chat funciona.

Diagnóstico do chat (Configurações → Diagnóstico do chat): desligado por padrão; o dono liga por 1 hora (desliga sozinho ou no botão). Cada chamada ao provedor gera um registro com data/hora, provedor, modelo, endereço sem chave, ferramentas enviadas, tamanho do prompt, status HTTP, eventos do stream, finish_reason, nomes das ferramentas e o erro resumido. Nunca guarda chave, segredos nem o texto das mensagens. Os registros ficam só em memória, somem em 24 h ou no botão "Apagar registros", só o dono vê os próprios, e a tela filtra por provedor e copia tudo para colar no chat. Vale para todos os provedores.

## Histórico
O aviso "Conexão com o provedor … não foi estabelecida" (ex.: Gemini) passou a informar o motivo curto da falha de rede.

## Limitações conhecidas
Painel de uso por provedor (tokens, custo, requisições, limites) ainda não existe.
