.PHONY: up down tf-init tf-apply build test verify verify-e2e

COMPOSE_FILE := docker-compose.yml
INFRA_DIR := infra
BACKEND_DIR := backend

up:
	docker compose -f $(COMPOSE_FILE) up -d

down:
	docker compose -f $(COMPOSE_FILE) down -v

tf-init:
	terraform -chdir=$(INFRA_DIR) init

tf-apply:
	terraform -chdir=$(INFRA_DIR) apply -auto-approve

build:
	mvn -f $(BACKEND_DIR)/pom.xml -B package -DskipTests

test:
	mvn -f $(BACKEND_DIR)/pom.xml -B test

verify:
	docker compose -f $(COMPOSE_FILE) config -q
	terraform -chdir=$(INFRA_DIR) fmt -check -recursive
	terraform -chdir=$(INFRA_DIR) validate
	mvn -f $(BACKEND_DIR)/pom.xml -B verify

verify-e2e:
	./scripts/verify-e2e.sh
