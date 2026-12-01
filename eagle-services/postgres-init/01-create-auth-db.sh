#!/bin/bash
set -euo pipefail

# PostgreSQL 镜像已创建 POSTGRES_DB，另建 Auth 的独立数据库。
psql -X -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
    -v auth_db="${AUTH_DB_NAME:-eagle_auth}" <<'SQL'
SELECT format('CREATE DATABASE %I', :'auth_db')
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = :'auth_db')
\gexec
SQL
