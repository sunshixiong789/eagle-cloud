#!/bin/sh
set -eu

# 1. 运行期环境变量默认值（一次构建，多环境注入；生产默认关闭 Mock 与未接通的 AI 入口）
: "${EAGLE_GATEWAY_UPSTREAM:=http://host.docker.internal:8080}"
: "${EAGLE_MAX_UPLOAD_MB:=10m}"
: "${EAGLE_CSP_SCRIPT_SRC:=}"
: "${EAGLE_CSP_CONNECT_SRC:=}"
: "${EAGLE_GATEWAY_URL:=}"
: "${EAGLE_OAUTH_CLIENT_ID:=eagleWeb}"
: "${EAGLE_OAUTH_REDIRECT_URI:=}"
: "${EAGLE_OAUTH_POST_LOGOUT_REDIRECT_URI:=}"
: "${EAGLE_TENANT_ENABLED:=true}"
: "${EAGLE_ENABLE_MOCK:=false}"
: "${EAGLE_ENABLE_REMOTE_MF:=false}"
: "${EAGLE_ENABLE_AI:=false}"
: "${EAGLE_AI_ENDPOINT:=/system/api/ai/chat}"
: "${EAGLE_TELEMETRY_ENDPOINT:=}"
: "${EAGLE_ALLOWED_REMOTE_ORIGINS:=}"
: "${EAGLE_REMOTES_JSON:=[]}"
: "${EAGLE_RUNTIME_CONFIG_DIR:=/tmp/eagle-runtime}"

export EAGLE_GATEWAY_UPSTREAM EAGLE_MAX_UPLOAD_MB EAGLE_CSP_SCRIPT_SRC EAGLE_CSP_CONNECT_SRC

json_string() {
  printf '%s' "$1" | awk '
    BEGIN { ORS=""; printf "\"" }
    {
      if (NR > 1) printf "\\n"
      gsub(/\\/, "\\\\")
      gsub(/"/, "\\\"")
      gsub(/\r/, "\\r")
      gsub(/\t/, "\\t")
      printf "%s", $0
    }
    END { printf "\"" }
  '
}

json_bool() {
  case "$(printf '%s' "$1" | tr '[:upper:]' '[:lower:]')" in
    true|1) printf 'true' ;;
    *) printf 'false' ;;
  esac
}

validate_remotes_json() {
  trimmed=$(printf '%s' "$1" | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')
  case "$trimmed" in
    \[*\]) printf '%s' "$trimmed" ;;
    *) printf '[]' ;;
  esac
}

# 2. 渲染 Nginx 配置与共享安全响应头片段（仅替换显式白名单变量，保留 Nginx 内置 $uri/$host）
envsubst '${EAGLE_CSP_SCRIPT_SRC} ${EAGLE_CSP_CONNECT_SRC}' \
  < /etc/nginx/templates/security-headers.conf.template \
  > /etc/nginx/conf.d/security-headers.inc

envsubst '${EAGLE_GATEWAY_UPSTREAM} ${EAGLE_MAX_UPLOAD_MB}' \
  < /etc/nginx/templates/default.conf.template \
  > /etc/nginx/conf.d/default.conf

# 3. 安全序列化生成浏览器运行期配置脚本 /tmp/eagle-runtime/env-config.js（兼容只读根文件系统）
mkdir -p "${EAGLE_RUNTIME_CONFIG_DIR}"
cat <<EOF > "${EAGLE_RUNTIME_CONFIG_DIR}/env-config.js"
window.__EAGLE_RUNTIME_CONFIG__ = {
  gatewayUrl: $(json_string "${EAGLE_GATEWAY_URL}"),
  oauthClientId: $(json_string "${EAGLE_OAUTH_CLIENT_ID}"),
  oauthRedirectUri: $(json_string "${EAGLE_OAUTH_REDIRECT_URI}"),
  oauthPostLogoutRedirectUri: $(json_string "${EAGLE_OAUTH_POST_LOGOUT_REDIRECT_URI}"),
  tenantEnabled: $(json_bool "${EAGLE_TENANT_ENABLED}"),
  enableMock: $(json_bool "${EAGLE_ENABLE_MOCK}"),
  enableRemoteMf: $(json_bool "${EAGLE_ENABLE_REMOTE_MF}"),
  enableAi: $(json_bool "${EAGLE_ENABLE_AI}"),
  aiEndpoint: $(json_string "${EAGLE_AI_ENDPOINT}"),
  telemetryEndpoint: $(json_string "${EAGLE_TELEMETRY_ENDPOINT}"),
  allowedRemoteOrigins: $(json_string "${EAGLE_ALLOWED_REMOTE_ORIGINS}"),
  remotes: $(validate_remotes_json "${EAGLE_REMOTES_JSON}")
};
EOF

exec nginx -g "daemon off;"
