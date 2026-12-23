#!/bin/sh
set -eu

# 1. 运行期环境变量默认值（一次构建，多环境注入）
: "${EAGLE_GATEWAY_UPSTREAM:=http://host.docker.internal:8080}"
: "${EAGLE_MAX_UPLOAD_MB:=10m}"
: "${EAGLE_CSP_SCRIPT_SRC:=}"
: "${EAGLE_CSP_CONNECT_SRC:=}"
: "${EAGLE_GATEWAY_URL:=}"
: "${EAGLE_OAUTH_CLIENT_ID:=eagleWeb}"
: "${EAGLE_ENABLE_MOCK:=false}"
: "${EAGLE_ENABLE_REMOTE_MF:=false}"
: "${EAGLE_ENABLE_AI:=true}"
: "${EAGLE_AI_ENDPOINT:=/system/api/ai/chat}"
: "${EAGLE_TELEMETRY_ENDPOINT:=}"
: "${EAGLE_REMOTES_JSON:=[]}"

export EAGLE_GATEWAY_UPSTREAM EAGLE_MAX_UPLOAD_MB EAGLE_CSP_SCRIPT_SRC EAGLE_CSP_CONNECT_SRC

# 2. 渲染 Nginx 配置（仅替换显式白名单变量，保留 Nginx 内置 $uri/$host）
envsubst '${EAGLE_GATEWAY_UPSTREAM} ${EAGLE_MAX_UPLOAD_MB} ${EAGLE_CSP_SCRIPT_SRC} ${EAGLE_CSP_CONNECT_SRC}' \
  < /etc/nginx/templates/default.conf.template \
  > /etc/nginx/conf.d/default.conf

# 3. 生成浏览器运行期配置脚本 /env-config.js
cat <<EOF > /usr/share/nginx/html/env-config.js
window.__EAGLE_RUNTIME_CONFIG__ = {
  gatewayUrl: "${EAGLE_GATEWAY_URL}",
  oauthClientId: "${EAGLE_OAUTH_CLIENT_ID}",
  enableMock: ${EAGLE_ENABLE_MOCK},
  enableRemoteMf: ${EAGLE_ENABLE_REMOTE_MF},
  enableAi: ${EAGLE_ENABLE_AI},
  aiEndpoint: "${EAGLE_AI_ENDPOINT}",
  telemetryEndpoint: "${EAGLE_TELEMETRY_ENDPOINT}",
  remotes: ${EAGLE_REMOTES_JSON}
};
EOF

exec nginx -g "daemon off;"
