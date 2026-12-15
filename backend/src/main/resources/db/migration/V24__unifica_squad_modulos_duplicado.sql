-- Limpeza pontual (pedido do admin): o time "Módulos" da empresa Sistema ficou duplicado.
-- #14 modulos-2 = o da pasta Sistema/Módulos (fica); #16 modulos = sem pasta, projetos #73–#84 repetidos (sai).
-- Só age se tudo bater com o que foi aprovado (ids, slug, sem pasta, mesmo dono e empresa); senão não faz nada
-- (banco vazio da homologação ou dono diferente: nada muda). Idempotente: depois de rodar, o #16 não existe mais.
DO $$
DECLARE
  dono VARCHAR(255);
  destino BIGINT := 14;
  origem BIGINT := 16;
  par RECORD;
BEGIN
  SELECT o.owner INTO dono
    FROM squad o JOIN squad d ON d.owner = o.owner
   WHERE o.id = origem AND o.slug = 'modulos' AND o.pasta IS NULL
     AND d.id = destino AND d.slug = 'modulos-2' AND d.pasta IS NOT NULL
     AND d.empresa_id IS NOT DISTINCT FROM o.empresa_id;
  IF dono IS NULL THEN RETURN; END IF;

  -- projetos do #16 (só os #73–#84 aprovados): tarefas vão para o projeto de mesmo slug do #14
  FOR par IN
    SELECT po.id AS de, pd.id AS para
      FROM projeto po JOIN projeto pd ON pd.squad_id = destino AND pd.slug = po.slug AND pd.owner = dono
     WHERE po.squad_id = origem AND po.owner = dono AND po.id BETWEEN 73 AND 84
  LOOP
    UPDATE tarefa SET projeto_id = par.para WHERE projeto_id = par.de AND owner = dono;
  END LOOP;

  -- tarefas do #16: vão para o #14, no fim da coluna de cada status
  UPDATE tarefa t
     SET squad_id = destino,
         ordem = t.ordem + COALESCE((SELECT MAX(x.ordem) + 1 FROM tarefa x WHERE x.squad_id = destino AND x.status = t.status AND x.owner = dono), 0)
   WHERE t.squad_id = origem AND t.owner = dono;

  -- projeto repetido que ficou sem tarefa sai; o que ainda tiver tarefa (sem equivalente) fica com elas, no #14
  DELETE FROM projeto p
   WHERE p.squad_id = origem AND p.owner = dono AND p.id BETWEEN 73 AND 84
     AND NOT EXISTS (SELECT 1 FROM tarefa t WHERE t.projeto_id = p.id);
  UPDATE projeto p SET squad_id = destino
   WHERE p.squad_id = origem AND p.owner = dono AND p.id BETWEEN 73 AND 84
     AND NOT EXISTS (SELECT 1 FROM projeto q WHERE q.squad_id = destino AND q.slug = p.slug AND q.owner = dono);

  IF NOT EXISTS (SELECT 1 FROM projeto WHERE squad_id = origem) AND NOT EXISTS (SELECT 1 FROM tarefa WHERE squad_id = origem) THEN
    DELETE FROM squad WHERE id = origem AND owner = dono;
    -- slug de volta ao natural, se estiver livre
    UPDATE squad SET slug = 'modulos' WHERE id = destino AND owner = dono
       AND NOT EXISTS (SELECT 1 FROM squad WHERE owner = dono AND slug = 'modulos');
  END IF;
END $$;
