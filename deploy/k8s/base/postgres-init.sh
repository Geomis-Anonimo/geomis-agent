#!/bin/sh
# Roda só na primeira subida do Postgres (volume vazio).
# A Evolution ganha usuário e banco próprios: ela não enxerga o banco do Geomis.
set -eu

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
  -v evo_pass="$EVOLUTION_DB_PASSWORD" <<'SQL'
CREATE ROLE evolution LOGIN PASSWORD :'evo_pass';
CREATE DATABASE evolution OWNER evolution;
REVOKE ALL ON DATABASE geomis FROM PUBLIC;
SQL
