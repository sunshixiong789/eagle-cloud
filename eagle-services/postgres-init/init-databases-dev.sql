-- 使用目标服务的数据库角色连接 PostgreSQL，再执行此脚本创建两座空库。
-- psql -X -U eagle -d postgres -f init-databases-dev.sql
-- 可通过 -v system_db=... 和 -v auth_db=... 指定库名。Flyway 随服务启动建表。
\set ON_ERROR_STOP on

\if :{?system_db}
\else
    \set system_db eagle_system
\endif
\if :{?auth_db}
\else
    \set auth_db eagle_auth
\endif

SELECT DISTINCT format('CREATE DATABASE %I', requested.name)
FROM (VALUES (:'system_db'), (:'auth_db')) AS requested(name)
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = requested.name)
\gexec
