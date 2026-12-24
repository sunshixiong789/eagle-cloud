# syntax=docker/dockerfile:1.7

ARG NODE_IMAGE=node:22-alpine
ARG NGINX_IMAGE=nginxinc/nginx-unprivileged:1.27-alpine

FROM ${NODE_IMAGE} AS builder
ARG BUILD_TARGET=shell
ARG APP_RELEASE=dev
ENV PUBLIC_APP_RELEASE=${APP_RELEASE}
WORKDIR /app

RUN corepack enable

COPY .npmrc package.json pnpm-lock.yaml pnpm-workspace.yaml turbo.json tsconfig.base.json ./
COPY apps ./apps
COPY modules ./modules
COPY packages ./packages

RUN pnpm install --frozen-lockfile

RUN if [ "$BUILD_TARGET" = "ops-remote" ]; then \
      pnpm build:remotes && cp -r apps/ops-remote/dist /app/out; \
    else \
      pnpm build:shell && cp -r apps/shell/dist /app/out; \
    fi

FROM ${NGINX_IMAGE} AS runtime
ARG APP_RELEASE=dev
LABEL org.opencontainers.image.title="eagle-cloud-web" \
      org.opencontainers.image.version="${APP_RELEASE}"
USER 101

COPY --chown=101:101 --from=builder /app/out /usr/share/nginx/html
COPY --chown=101:101 deploy/docker/nginx.conf.template /etc/nginx/templates/default.conf.template
COPY --chown=101:101 deploy/docker/security-headers.conf.template /etc/nginx/templates/security-headers.conf.template
COPY --chown=101:101 deploy/docker/entrypoint.sh /usr/local/bin/eagle-entrypoint.sh

RUN chmod +x /usr/local/bin/eagle-entrypoint.sh

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=3s --start-period=5s --retries=3 \
  CMD wget -qO- http://127.0.0.1:8080/healthz >/dev/null || exit 1

ENTRYPOINT ["/usr/local/bin/eagle-entrypoint.sh"]
