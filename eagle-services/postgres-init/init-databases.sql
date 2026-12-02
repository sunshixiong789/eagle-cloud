-- 创建 Eagle System 与 Auth 所需的空库（幂等）。
-- Docker 首次初始化时自动读取 POSTGRES_DB / DB_NAME / AUTH_DB_NAME；
-- 手动执行：psql -X -U eagle -d postgres -f init-databases.sql（可用 -v system_db=... -v auth_db=... 覆盖）。
\set ON_ERROR_STOP on

\if :{?system_db}
\else
    \set system_db `printf '%s' "${DB_NAME:-${POSTGRES_DB:-eagle_system}}"`
\endif
\if :{?auth_db}
\else
    \set auth_db `printf '%s' "${AUTH_DB_NAME:-eagle_auth}"`
\endif

SELECT DISTINCT format('CREATE DATABASE %I', requested.name)
FROM (VALUES (:'system_db'), (:'auth_db')) AS requested(name)
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = requested.name)
\gexec
