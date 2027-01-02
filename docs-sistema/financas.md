## Estado atual
Módulo Finanças (parte 1 de 3), para todos os usuários. Cada pessoa cadastra a própria credencial do Meu Pluggy / Pluggy Passport e até 5 conexões (itemId e apelido). A primeira carga traz sempre os últimos 90 dias; depois sincroniza todo dia às 04:00 e pelo botão, relendo os últimos 7 dias. Telas: visão geral, extrato consolidado com filtros e detalhe, faturas, investimentos e configuração, mais contas e lançamentos manuais. No banco é somente leitura e nada financeiro vai para a IA.

## Histórico
Criada a parte 1: conexões Pluggy, sincronização, extrato, faturas, investimentos e lançamentos manuais.

## O que faz hoje
Mostra contas, saldos, extrato, faturas e investimentos vindos da Pluggy e registra lançamentos manuais (REGRAS 26).

## Regras
- Cada usuário só vê os próprios dados; o Client Secret fica criptografado e nunca volta para a tela.
- Primeira carga sempre de 90 dias; no máximo 5 conexões por usuário.
- Transações do Open Finance não são editadas nem excluídas, só a observação.
- Onde havia dados e vem vazio, a conexão pede para verificar o consentimento no Passport e nada é apagado.

## Limitações conhecidas
- A fatura aberta não vem do banco: o valor é uma estimativa.
- O pagamento da fatura aparece como saída na conta, além das compras no cartão, então as saídas podem contar duas vezes.
- Logotipos dos bancos aparecem como a inicial do nome.

## Backlog / ideias
- Parte 2: categorias próprias, regras, divisão de transação, orçamento, avisos e ferramentas do agente.
- Parte 3: importador de NFC-e.
