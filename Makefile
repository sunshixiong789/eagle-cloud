SHELL := /bin/sh
GRADLE ?= ./gradlew
WEB := pnpm --dir web
STACK ?= eagle-fullstack
DEV_ENV ?= eagle-services/.env.dev
export WEB_PORT ?= 3000
export GATEWAY_SERVER_PORT ?= 8080
COMPOSE = docker compose -p $(STACK) --env-file "$(DEV_ENV)" -f eagle-services/docker-compose.yml -f deploy/fullstack/compose.yml
GATEWAY = http://localhost:$(GATEWAY_SERVER_PORT)

.PHONY: help install-web api api-check dev dev-web dev-backend stop test-backend test-web test-e2e test-live check build
help:
	@echo 'make install-web | api | api-check | dev | dev-web | dev-backend | stop | test-backend | test-web | test-e2e | test-live | check | build'

install-web:
	$(WEB) install --frozen-lockfile

api:
	$(GRADLE) updateOpenApiContracts
	$(WEB) gen:api --from-backend

api-check:
	$(WEB) gen:api --from-backend --check

dev-web:
	PORT=$(WEB_PORT) $(WEB) dev

dev-backend:
	@$(COMPOSE) config --quiet
	$(GRADLE) stageBootJar
	$(COMPOSE) up -d --wait --wait-timeout 240 postgres redis consul rabbitmq
	$(COMPOSE) up -d --no-deps --force-recreate --wait --wait-timeout 240 auth system gateway
	@for attempt in 1 2 3 4 5 6; do \
		PUBLIC_GATEWAY_URL=$(GATEWAY) PUBLIC_ENABLE_MOCK=false node web/scripts/verify-backend.mjs --strict && exit 0; \
		sleep 5; \
	done; exit 1

dev: dev-backend
	PORT=$(WEB_PORT) PUBLIC_ENABLE_MOCK=false PUBLIC_GATEWAY_URL=$(GATEWAY) $(WEB) dev

stop:
	$(COMPOSE) down

test-backend:
	$(GRADLE) build jacocoTestCoverageVerification

test-web:
	$(WEB) check
	$(WEB) test:coverage

test-e2e:
	$(WEB) test:e2e

test-live:
	E2E_PORT=$(WEB_PORT) PUBLIC_GATEWAY_URL=$(GATEWAY) $(WEB) test:e2e:live

check: api-check test-backend test-web

build:
	$(GRADLE) build
	$(WEB) build
