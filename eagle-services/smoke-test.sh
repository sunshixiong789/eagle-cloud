#!/usr/bin/env bash
set -euo pipefail

: "${SMOKE_DB_PASSWORD:?Set SMOKE_DB_PASSWORD for the disposable PostgreSQL instance}"
: "${SMOKE_REDIS_PASSWORD:?Set SMOKE_REDIS_PASSWORD for the disposable Redis instance}"
: "${SMOKE_RABBITMQ_PASSWORD:?Set SMOKE_RABBITMQ_PASSWORD for the disposable RabbitMQ instance}"

services_dir=$(cd "$(dirname "$0")" && pwd)
auth_port=18090
system_port=18082
for service in system auth; do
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
            export EAGLE_OAUTH_ISSUER="http://127.0.0.1:$auth_port"
            export EAGLE_ADMIN_PASSWORD=EagleSmoke-2026-Only
            export EAGLE_REMEMBER_ME_KEY=eagle-smoke-remember-me
        else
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
        export EAGLE_TRACING_SAMPLING_PROBABILITY=0
        exec java -jar "$artifact" "${launch_args[@]}"
    ) >"$log_file" 2>&1 &
    pid=$!
    pids+=("$pid")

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

# Auth 首次启动会发送管理员同步事件，先让 System 完成角色和队列初始化。
start_service system "$system_port"
start_service auth "$auth_port"
