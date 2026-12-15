## Estado atual
Board de tarefas (Empresa › Time › Projeto › Tarefa) espelha as pastas de Documentos. Time ou projeto arquivado porque a pasta sumiu (ou foi solta num move) e que volta com o mesmo nome, na mesma empresa (projeto: no mesmo time), é reaproveitado pela sincronização: mesmo id, mesmo slug, desarquivado; não nasce mais um time duplicado com sufixo "-2". Criar time na mão (`criar_squad` ou API) com nome já existente, sem diferenciar maiúsculas, é recusado (409). Time/projeto arquivado na mão nunca é reaproveitado. A proteção da pasta Sistema (sem Apagar, API 403) continua valendo.

## Regras
- Reaproveitamento só vale para registro sem pasta com a marca "pasta ausente"; o que foi criado e arquivado na mão fica como está.
- Nome de squad novo não pode repetir um existente (maiúsculas ignoradas).

## Histórico
Migração V24 uniu o time "Módulos" duplicado da empresa Sistema (#16 foi para o #14, tarefas e projetos #73–#84 movidos) e a sincronização passou a reaproveitar time/projeto que volta com o mesmo nome.
