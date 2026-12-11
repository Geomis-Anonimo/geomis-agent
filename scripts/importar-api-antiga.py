#!/usr/bin/env python3
"""
Migra lembretes e o board de tarefas da API antiga (SQLite, app/api/data/api.db) para o Geomis (Postgres).
Só lê o SQLite e gera um arquivo .sql; nada é alterado no banco antigo.

Uso:
  python3 scripts/importar-api-antiga.py caminho/para/api.db > importacao.sql
  # local (docker compose):
  docker compose exec -T postgres psql -U "$POSTGRES_USER" -d geomis -v ON_ERROR_STOP=1 < importacao.sql
  # Kubernetes:
  kubectl -n geomis exec -i postgres-0 -- sh -c 'psql -U "$POSTGRES_USER" -d geomis -v ON_ERROR_STOP=1' < importacao.sql

Rode com o Geomis já iniciado uma vez (tabelas criadas) e ANTES de cadastrar lembretes/tarefas novos.
Os lembretes ativos ganham a próxima ocorrência sozinhos quando o backend reinicia.
"""
import json
import re
import sqlite3
import sys
from datetime import datetime, timezone

if len(sys.argv) != 2:
    sys.exit(__doc__)

con = sqlite3.connect(f"file:{sys.argv[1]}?mode=ro", uri=True)
con.row_factory = sqlite3.Row


def snake(name: str) -> str:
    return re.sub(r"(?<!^)(?=[A-Z])", "_", name).lower()


def rows(table: str):
    try:
        return [{snake(k): r[k] for k in r.keys()} for r in con.execute(f"SELECT * FROM {table}")]
    except sqlite3.OperationalError:
        print(f"-- tabela {table} não encontrada no SQLite; pulando", file=sys.stderr)
        return []


def q(v):
    """Literal SQL seguro (aspas simples dobradas)."""
    if v is None:
        return "NULL"
    if isinstance(v, bool):
        return "TRUE" if v else "FALSE"
    if isinstance(v, (int, float)):
        return str(v)
    return "'" + str(v).replace("'", "''") + "'"


def ts(v):
    """Epoch em ms ou s, ou texto ISO -> timestamptz."""
    if v is None or v == "":
        return "NULL"
    if isinstance(v, (int, float)):
        sec = v / 1000 if v > 10_000_000_000 else v
        return q(datetime.fromtimestamp(sec, timezone.utc).isoformat())
    return q(str(v))


def boolean(v):
    return "TRUE" if v in (1, True, "1", "true", "TRUE") else "FALSE"


out = ["BEGIN;", "-- importação da API antiga"]

# ---------- lembretes ----------
for r in rows("lembrete"):
    out.append(
        "INSERT INTO lembrete (id, titulo, descricao, mensagem, rec_tipo, rec_data_hora, rec_hora, rec_dia_semana, rec_dia_mes, "
        "antecedencia_min, contexto_md, participantes_json, proxima_ocorrencia, proximo_disparo, ativo, criado_em) VALUES ("
        f"{q(r['id'])}, {q(r['titulo'])}, {q(r.get('descricao'))}, {q(r.get('mensagem'))}, {q(r['rec_tipo'])}, "
        f"{q(r.get('rec_data_hora'))}, {q(r.get('rec_hora'))}, {q(r.get('rec_dia_semana'))}, {q(r.get('rec_dia_mes'))}, "
        f"{q(r.get('antecedencia_min') or 5)}, {q(r.get('contexto_md'))}, {q(r.get('participantes_json') or '[]')}, "
        # próximo disparo fica nulo: o backend recalcula na subida, com as regras novas
        f"NULL, NULL, {boolean(r.get('ativo', 1))}, {ts(r.get('criado_em')) if r.get('criado_em') else 'now()'});"
    )

# ---------- board ----------
for r in rows("squad"):
    out.append(f"INSERT INTO squad (id, slug, nome, ordem, arquivado) VALUES ({q(r['id'])}, {q(r['slug'])}, {q(r['nome'])}, "
               f"{q(r.get('ordem') or 0)}, {boolean(r.get('arquivado', 0))});")
for r in rows("projeto"):
    out.append(f"INSERT INTO projeto (id, squad_id, slug, nome, descricao, contexto_md, arquivado) VALUES ({q(r['id'])}, "
               f"{q(r['squad_id'])}, {q(r['slug'])}, {q(r['nome'])}, {q(r.get('descricao'))}, {q(r.get('contexto_md'))}, "
               f"{boolean(r.get('arquivado', 0))});")
for r in rows("tarefa"):
    try:
        tags = json.loads(r.get("tags") or r.get("tags_json") or "[]")
    except (TypeError, json.JSONDecodeError):
        tags = []
    tags_sql = "ARRAY[" + ", ".join(q(str(t)) for t in tags) + "]::text[]" if tags else "'{}'::text[]"
    out.append(
        "INSERT INTO tarefa (id, squad_id, projeto_id, titulo, descricao, status, prioridade, tags, link, motivo_bloqueio, ordem, "
        "criada_em, atualizada_em, concluida_em) VALUES ("
        f"{q(r['id'])}, {q(r['squad_id'])}, {q(r.get('projeto_id'))}, {q(r['titulo'])}, {q(r.get('descricao'))}, "
        f"{q(r.get('status') or 'A_FAZER')}, {q(r.get('prioridade') or 'MEDIA')}, {tags_sql}, {q(r.get('link'))}, "
        f"{q(r.get('motivo_bloqueio'))}, {q(r.get('ordem') or 0)}, "
        f"{ts(r.get('criada_em')) if r.get('criada_em') else 'now()'}, {ts(r.get('atualizada_em')) if r.get('atualizada_em') else 'now()'}, "
        f"{ts(r.get('concluida_em'))});"
    )

# sequências continuam depois dos ids importados
for t in ("lembrete", "squad", "projeto", "tarefa"):
    out.append(f"SELECT setval(pg_get_serial_sequence('{t}', 'id'), GREATEST((SELECT COALESCE(MAX(id), 0) FROM {t}), 1));")
out.append("COMMIT;")
print("\n".join(out))
