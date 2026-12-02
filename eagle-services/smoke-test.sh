#!/usr/bin/env bash
set -euo pipefail

: "${SMOKE_DB_PASSWORD:?Set SMOKE_DB_PASSWORD for the disposable PostgreSQL instance}"
: "${SMOKE_REDIS_PASSWORD:?Set SMOKE_REDIS_PASSWORD for the disposable Redis instance}"
: "${SMOKE_RABBITMQ_PASSWORD:?Set SMOKE_RABBITMQ_PASSWORD for the disposable RabbitMQ instance}"

services_dir=$(cd "$(dirname "$0")" && pwd)
auth_port=18090
system_port=18082
gateway_port=18080
auth_to_system_secret=$(openssl rand -hex 24)
system_to_auth_secret=$(openssl rand -hex 24)
for service in system auth gateway; do
    if [[ ! -f "$services_dir/eagle-$service-service/build/docker/application.jar" ]]; then
        echo "Run ./gradlew stageBootJar before the smoke test." >&2
        exit 1
    fi
done

run_dir=$(mktemp -d)
pids=()
cleanup() {
    for pid in "${pids[@]}"; do
        kill "$pid" 2>/dev/null || true
    done
    for pid in "${pids[@]}"; do
        wait "$pid" 2>/dev/null || true
    done
    rm -rf -- "$run_dir"
}
trap cleanup EXIT

is_up() {
    curl -fsS --max-time 2 "http://127.0.0.1:$1/actuator/health$2" 2>/dev/null | grep -q '"status":"UP"'
}

wait_for_service() {
    local service=$1 port=$2 pid=$3 log_file=$4
    for ((attempt=0; attempt<120; attempt++)); do
        if ! kill -0 "$pid" 2>/dev/null; then
            break
        fi
        if is_up "$port" '' && is_up "$port" /readiness; then
            echo "eagle-$service-service started and reported UP"
            return
        fi
        sleep 1
    done

    echo "eagle-$service-service did not report UP" >&2
    tail -n 250 "$log_file" >&2
    return 1
}

start_service() {
    local service=$1 port=$2 pid
    local artifact="$services_dir/eagle-$service-service/build/docker/application.jar"
    local log_file="$run_dir/$service.log"
    (
        cd "$run_dir"
        launch_args=(--server.address=127.0.0.1 "--server.port=$port")
        if [[ "$service" == auth ]]; then
            export EAGLE_JWT_KEYSTORE_PASSWORD=eagle-smoke-key
            keytool -genkeypair -alias eagle-jwt -keyalg RSA -keysize 2048 -validity 1 \
                -storetype PKCS12 -keystore "$run_dir/jwt.p12" -storepass:env EAGLE_JWT_KEYSTORE_PASSWORD \
                -dname "CN=Eagle CI" -noprompt
            launch_args+=("--eagle.jwt.keystore-location=file:$run_dir/jwt.p12")
            export EAGLE_AUTH_TO_SYSTEM_SECRET="$auth_to_system_secret"
            export EAGLE_AUTHORIZATION_SYSTEM_ENABLED=true
            launch_args+=("--spring.cloud.discovery.client.simple.instances.system[0].uri=http://127.0.0.1:$system_port")
            export EAGLE_ADMIN_PASSWORD=EagleSmoke-2026-Only
            export EAGLE_REMEMBER_ME_KEY=eagle-smoke-remember-me
        else
            launch_args+=("--spring.cloud.discovery.client.simple.instances.auth[0].uri=http://127.0.0.1:$auth_port")
            export EAGLE_OAUTH_JWK_SET_URI="http://127.0.0.1:$auth_port/oauth2/jwks"
        fi
        export SPRING_PROFILES_ACTIVE=prod
        export SPRING_CLOUD_CONSUL_ENABLED=false
        export SPRING_CLOUD_CONSUL_CONFIG_ENABLED=false
        export SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:${SMOKE_DB_PORT:-5432}/eagle_$service"
        export SPRING_DATASOURCE_USERNAME="${SMOKE_DB_USERNAME:-eagle}"
        export SPRING_DATASOURCE_PASSWORD="$SMOKE_DB_PASSWORD"
        export SPRING_DATA_REDIS_HOST=127.0.0.1
        export SPRING_DATA_REDIS_PORT="${SMOKE_REDIS_PORT:-6379}"
        export SPRING_DATA_REDIS_PASSWORD="$SMOKE_REDIS_PASSWORD"
        export SPRING_RABBITMQ_HOST=127.0.0.1
        export SPRING_RABBITMQ_PORT="${SMOKE_RABBITMQ_PORT:-5672}"
        export SPRING_RABBITMQ_USERNAME="${SMOKE_RABBITMQ_USERNAME:-eagle}"
        export SPRING_RABBITMQ_PASSWORD="$SMOKE_RABBITMQ_PASSWORD"
        export SPRING_RABBITMQ_VIRTUAL_HOST=/
        export EAGLE_SYSTEM_TO_AUTH_SECRET="$system_to_auth_secret"
        export EAGLE_OAUTH_ISSUER="http://127.0.0.1:$auth_port"
        export EAGLE_OAUTH_TOKEN_URI="$EAGLE_OAUTH_ISSUER/oauth2/token"
        export EAGLE_TRACING_SAMPLING_PROBABILITY=0
        exec java -jar "$artifact" "${launch_args[@]}"
    ) >"$log_file" 2>&1 &
    pid=$!
    pids+=("$pid")

    wait_for_service "$service" "$port" "$pid" "$log_file"
}

start_gateway() {
    local artifact="$services_dir/eagle-gateway-service/build/docker/application.jar"
    local log_file="$run_dir/gateway.log"
    local consul_host="${SMOKE_CONSUL_HOST:-}"
    local consul_port="${SMOKE_CONSUL_PORT:-8500}"
    local expected_origin="https://smoke.example.com"

    if [[ -n "$consul_host" ]]; then
        expected_origin="https://consul-smoke.example.com"
        curl -fsS -X PUT --data-binary "CORS_ALLOWED_ORIGINS: \"$expected_origin\"" \
            "http://$consul_host:$consul_port/v1/kv/config/gateway-server,prod/data" >/dev/null
    fi

    (
        cd "$run_dir"
        export SPRING_PROFILES_ACTIVE=prod
        export REDIS_HOST=127.0.0.1
        export REDIS_PORT="${SMOKE_REDIS_PORT:-6379}"
        export REDIS_PASSWORD="$SMOKE_REDIS_PASSWORD"
        export EAGLE_TRACING_SAMPLING_PROBABILITY=0
        if [[ -n "$consul_host" ]]; then
            unset CORS_ALLOWED_ORIGINS || true
            export CONSUL_HOST="$consul_host"
            export CONSUL_PORT="$consul_port"
            export CONSUL_CONFIG_ENABLED=true
            export CONSUL_DISCOVERY_ENABLED=true
            export CONSUL_INSTANCE_IP=127.0.0.1
        else
            export SPRING_CLOUD_CONSUL_ENABLED=false
            export CONSUL_CONFIG_ENABLED=false
            export CONSUL_DISCOVERY_ENABLED=false
            export CORS_ALLOWED_ORIGINS="$expected_origin"
        fi
        exec java -jar "$artifact" --server.address=127.0.0.1 "--server.port=$gateway_port"
    ) >"$log_file" 2>&1 &
    local pid=$!
    pids+=("$pid")

    wait_for_service gateway "$gateway_port" "$pid" "$log_file"

    if grep -q "LoadBalancerCaffeineWarnLogger" "$log_file"; then
        echo "Gateway reported LoadBalancerCaffeineWarnLogger warning" >&2
        return 1
    fi

    if [[ -n "$consul_host" ]]; then
        if ! curl -fsS -D - -o /dev/null -X OPTIONS "http://127.0.0.1:$gateway_port/actuator/health" \
            -H "Origin: $expected_origin" \
            -H "Access-Control-Request-Method: GET" | grep -qi "access-control-allow-origin: $expected_origin"; then
            echo "Gateway CORS preflight did not reflect Consul KV origin: $expected_origin" >&2
            tail -n 100 "$log_file" >&2
            return 1
        fi
        local registered=0
        for ((attempt=0; attempt<15; attempt++)); do
            if curl -fsS "http://$consul_host:$consul_port/v1/catalog/service/gateway-server" | grep -Eq '"ServiceName"[[:space:]]*:[[:space:]]*"gateway-server"'; then
                registered=1
                break
            fi
            sleep 1
        done
        if [[ "$registered" -ne 1 ]]; then
            echo "Gateway did not register with Consul" >&2
            tail -n 100 "$log_file" >&2
            return 1
        fi
        echo "eagle-gateway-service verified Consul KV config and service discovery"
    fi
}

# Auth 首次启动会发送管理员同步事件，先让 System 完成角色和队列初始化。
start_service system "$system_port"
start_service auth "$auth_port"
start_gateway

EAGLE_AUTH_TO_SYSTEM_SECRET="$auth_to_system_secret" EAGLE_SYSTEM_TO_AUTH_SECRET="$system_to_auth_secret" \
    python3 "$services_dir/smoke-internal-oauth.py" "$auth_port" "$system_port"

gateway_internal_code=$(curl -sS -o /dev/null -w "%{http_code}" --max-time 5 \
    "http://127.0.0.1:$gateway_port/accounts/internal/ping")
if [[ "$gateway_internal_code" != "403" ]]; then
    echo "Expected gateway /accounts/internal/** call to return 403, got HTTP $gateway_internal_code" >&2
    tail -n 100 "$run_dir/gateway.log" >&2
    exit 1
fi

curl -fsS --max-time 5 "http://127.0.0.1:$auth_port/.well-known/openid-configuration" | grep -q '"issuer"'

for service in auth system; do
    if ! grep -q "异步执行器初始化完成(虚拟线程)" "$run_dir/$service.log"; then
        echo "eagle-$service-service did not initialize virtual-thread async executor" >&2
        tail -n 100 "$run_dir/$service.log" >&2
        exit 1
    fi
done

echo "All runtime architecture smoke checks passed"
