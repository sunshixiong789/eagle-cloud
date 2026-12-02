# syntax=docker/dockerfile:1
#
# Eagle Cloud 统一服务运行镜像 —— 两阶段提取（lib/ 与 application.jar 分层复用）。
#
# 前置：宿主机先执行 `./gradlew stageBootJar`。
#      ⚠️ 别在 gradle 还在写 jar 的时候起 docker build —— 半成品 jar 会以
#         "Invalid or corrupt jarfile" 形式在容器里炸。等 gradle 退出再构建。

FROM eclipse-temurin:25-jre-alpine AS extractor
WORKDIR /work
ARG JAR_FILE
COPY ${JAR_FILE} application.jar
RUN java -Djarmode=tools -jar application.jar extract --destination extracted

FROM eclipse-temurin:25-jre-alpine
LABEL maintainer="eagle"

ARG SERVER_PORT=8080
ARG DEFAULT_JAVA_OPTS="-server -XX:+UseContainerSupport -XX:MaxRAMPercentage=50.0 -XX:InitialRAMPercentage=25.0 -XX:+ExitOnOutOfMemoryError -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/app/logs/heapdump -Dfile.encoding=UTF-8"

ENV TZ=Asia/Shanghai \
    LANG=C.UTF-8 \
    EAGLE_STORAGE_BASE_PATH=/data/eagle/storage \
    JAVA_OPTS="${DEFAULT_JAVA_OPTS}" \
    JAVA_OPTS_APPEND=""

# tzdata：镜像自带的 zoneinfo 不含 Asia/Shanghai，日志时间会按 UTC 走。
# /app/logs 与 /data/eagle/storage 必须在镜像里预建并归属 spring：compose 把命名卷挂到这里，
# 镜像里没有该目录时 Docker 会以 root 属主新建卷，非 root 的 spring 用户无法写入。
RUN apk add --no-cache tzdata \
    && cp /usr/share/zoneinfo/Asia/Shanghai /etc/localtime \
    && echo 'Asia/Shanghai' > /etc/timezone \
    && addgroup -S spring && adduser -S spring -G spring \
    && mkdir -p /usr/app/config /app/logs/heapdump /data/eagle/storage \
    && chown -R spring:spring /usr/app /app/logs /data/eagle/storage

WORKDIR /usr/app

# 先拷贝变动频率低的第三方依赖，再拷贝业务 application.jar，提升镜像层复用率。
COPY --from=extractor --chown=spring:spring /work/extracted/lib/ ./lib/
COPY --from=extractor --chown=spring:spring /work/extracted/application.jar ./application.jar

VOLUME /usr/app/config
VOLUME /app/logs
VOLUME /data/eagle/storage

USER spring:spring

EXPOSE ${SERVER_PORT}

# CONSUL_INSTANCE_IP 空串归一化为「未定义」：compose 的 environment 无法条件性省略键，
# 不填时注入的是空串而非缺省。空串会顶掉 application.yml 里
# ${CONSUL_INSTANCE_IP:${spring.cloud.client.ip-address}} 的回落（Spring 的 :default
# 只在变量未定义时生效），使注册 Address 和健康检查 URL 都缺 host，实例被 Consul 注销。
ENTRYPOINT ["sh", "-c", "[ -n \"$CONSUL_INSTANCE_IP\" ] || unset CONSUL_INSTANCE_IP; exec java $JAVA_OPTS $JAVA_OPTS_APPEND -jar application.jar"]
