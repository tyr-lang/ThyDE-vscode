# Makefile für ThyDE Plugin
# Ermöglicht einfaches Bauen mit Docker (ohne Host-Maven oder npm)
# Build-Artefakte werden über Volume-Mounting direkt auf dem Host gespeichert

.PHONY: help build build-java build-extension build-and-run build-release integration-test semantic-test clean docker-build docker-up

SHELL := /bin/bash

# Farbcodes
GREEN := $(shell printf '\033[0;32m')
YELLOW := $(shell printf '\033[1;33m')
RED := $(shell printf '\033[0;31m')
NC := $(shell printf '\033[0m')

# Docker Konfiguration
MAVEN_IMAGE := maven:3-eclipse-temurin-21
BUILDER_IMAGE := thyde-builder
BUILDER_DOCKERFILE := Dockerfile.extension
MAVEN_CACHE_VOLUME := vscPlugin_maven_cache
NPM_CACHE_VOLUME := vscPlugin_npm_cache
JAVA_VERSION := 21

# Standard-Ziel
help:
	@echo "ThyDE Plugin Makefile (Docker-basiert)"
	@echo "====================================="
	@echo ""
	@echo "📦 Build-Ziele:"
	@echo "  make build           - Baut Java Server mit Docker"
	@echo "  make build-extension - Baut komplette VS Code Extension (.vsix)"
	@echo "  make build-and-run   - Baut Extension und lädt sie in VS Code"
	@echo "  make build-release   - Baut signierte Release-Version (erfordert Keystore!)"
	@echo "  make integration-test- Führt Tyr/LSP Integrationstests aus"
	@echo "  make semantic-test     - Führt Semantic Tokens Tests aus"
	@echo "  make build-no-cache  - Baut mit frischem Maven Cache"
	@echo ""
	@echo "🧹 Bereinigung:"
	@echo "  make clean           - Löscht Build-Artefakte"
	@echo "  make clean-all       - Löscht alles (inkl. Docker Volumes)"
	@echo ""

# Java Build mit Docker (nur Server)
build: build-java

# Keystore Setup - erstellt Dev-Keystore falls nicht vorhanden
ensure-keystore:
	@if [ ! -f server/signing/keystore.jks ]; then \
		echo "$(YELLOW)🔐 Keystore nicht gefunden. Erstelle Development-Keystore...$(NC)"; \
		mkdir -p server/signing; \
		keytool -genkeypair -alias thyde -keyalg RSA -keysize 2048 -validity 3650 \
			-keystore server/signing/keystore.jks -storepass changeit -keypass changeit \
			-dname "CN=ThyDE Dev, OU=Dev, O=ThyDE, L=Test, ST=Test, C=DE" -noprompt; \
		echo "$(GREEN)✅ Development-Keystore erstellt in server/signing/keystore.jks$(NC)"; \
	fi

# Java Build mit Docker (ohne Host-Maven/npm)
# Builds entirely in container temp dir, copies artifact to host with proper permissions
build-java: ensure-keystore
	@echo "$(GREEN)📦 Baue Java Language Server mit Docker...$(NC)"
	@echo "   (Kein Maven oder npm auf dem Host nötig)"
	@echo ""
	@if ! command -v docker > /dev/null 2>&1; then \
		echo "$(RED)❌ docker nicht gefunden. Installiere Docker.$(NC)"; \
		exit 1; \
	fi
	docker pull $(MAVEN_IMAGE)
	@echo "   Building in Docker container temp directory..."
	@mkdir -p server
	# Build entirely in container as current user, output to host
	# Use host temp dir for Maven cache to ensure proper permissions
	@mkdir -p /tmp/vscPlugin_m2_cache
	@USER_ID=$$(id -u); \
	GROUP_ID=$$(id -g); \
	docker run --rm \
		--user $$USER_ID:$$GROUP_ID \
		-v "$(shell pwd)/server:/workspace/server" \
		-v /tmp/vscPlugin_m2_cache:/home/user/.m2 \
		$(MAVEN_IMAGE) \
		sh -c "mkdir -p /home/user/.m2 && \
			cd /workspace/server && \
			mvn install:install-file -Dfile=lib/tyr.tooling.sdk.jar -DgroupId=tyr.tooling -DartifactId=sdk -Dversion=1.0 -Dpackaging=jar -q -Dmaven.repo.local=/home/user/.m2 && \
			mvn clean package -q -DskipTests -Dskip.signing=true -Dmaven.repo.local=/home/user/.m2"
	@echo ""
	@echo "$(GREEN)✅ Build abgeschlossen!$(NC)"
	@echo "   JAR: server/thyde-lsp-server.jar"

# Integrationstests mit echtem Tyr Compiler und LSP-Server
integration-test:
	@echo "$(GREEN)⚡ Führe Tyr/LSP Integrationstests aus...$(NC)"
	cd server && \
		mvn install:install-file -Dfile=lib/tyr.tooling.sdk.jar -DgroupId=tyr.tooling -DartifactId=sdk -Dversion=1.0 -Dpackaging=jar -q && \
		mvn test -Dtest='TestExecutionIntegrationTest,SemanticTokensHandlerTest,SemanticTokensIntegrationTest' -Dskip.signing=true

# Nur Semantic Tokens Tests
semantic-test:
	@echo "$(GREEN)⚡ Führe Semantic Tokens Tests aus...$(NC)"
	cd server && \
		mvn install:install-file -Dfile=lib/tyr.tooling.sdk.jar -DgroupId=tyr.tooling -DartifactId=sdk -Dversion=1.0 -Dpackaging=jar -q && \
		mvn test -Dtest='SemanticTokensHandlerTest,SemanticTokensIntegrationTest' -Dskip.signing=true

# Komplette VS Code Extension bauen (inkl. Java Server + TypeScript + .vsix)
build-extension: ensure-keystore
	@echo "$(GREEN)📦 Baue komplette VS Code Extension...$(NC)"
	@echo ""
	@if ! command -v docker > /dev/null 2>&1; then \
		echo "$(RED)❌ docker nicht gefunden. Installiere Docker.$(NC)"; \
		exit 1; \
	fi
	# Baue Builder-Image falls nicht vorhanden
	@if ! docker image inspect $(BUILDER_IMAGE) > /dev/null 2>&1; then \
		echo "$(YELLOW)🐳 Baue Builder-Image...$(NC)"; \
		docker build -t $(BUILDER_IMAGE) -f $(BUILDER_DOCKERFILE) .; \
	fi
	@mkdir -p /tmp/vscPlugin_m2_cache /tmp/vscPlugin_npm_cache
	# Copy source to container, build in temp, copy artifacts back
	# Use current user to ensure proper file permissions
	@USER_ID=$$(id -u); \
	GROUP_ID=$$(id -g); \
	docker run --rm \
		--user $$USER_ID:$$GROUP_ID \
		-v "$(shell pwd):/workspace" \
		-v /tmp/vscPlugin_m2_cache:/tmp/m2-cache \
		-v /tmp/vscPlugin_npm_cache:/tmp/npm-cache \
		$(BUILDER_IMAGE) \
		sh -c "cp -r /workspace /tmp/build && \
			mkdir -p /tmp/build/server/target && \
			cd /tmp/build/server && \
			mvn install:install-file -Dfile=lib/tyr.tooling.sdk.jar -DgroupId=tyr.tooling -DartifactId=sdk -Dversion=1.0 -Dpackaging=jar -q -Dmaven.repo.local=/tmp/m2-cache && \
			mvn clean package -q -DskipTests -Dskip.signing=true -Dmaven.repo.local=/tmp/m2-cache && \
			cd /tmp/build && \
			export npm_config_cache=/tmp/npm-cache && \
			npm install && \
			npm run compile && \
			npx vsce package && \
			cp /tmp/build/*.vsix /workspace/ && \
			cp /tmp/build/server/target/thyde-lsp-server.jar /workspace/server/"
	@echo ""
	@echo "$(GREEN)✅ Extension Build abgeschlossen!$(NC)"
	@echo "   VSIX: thyde-*.vsix"

# Baut Extension und lädt sie direkt in VS Code
build-and-run: build-extension
	@echo ""
	@VIX_FILE=$$(ls thyde-*.vsix 2>/dev/null | head -1); \
	if [ -n "$$VIX_FILE" ]; then \
		echo "$(GREEN)📥 Installiere Extension in VS Code...$(NC)"; \
		code --install-extension "$$VIX_FILE"; \
		echo "$(GREEN)✅ Extension geladen! Starte VS Code oder lade Extension neu.$(NC)"; \
	else \
		echo "$(RED)❌ Keine VSIX-Datei gefunden. Build fehlerhaft?$(NC)"; \
		false; \
	fi

# Release Build - erfordert existierenden Keystore
build-release: ensure-keystore
	@echo "$(GREEN)📦 Baue signierte Release-Version...$(NC)"
	@echo ""
	@if [ ! -f server/signing/keystore.jks ]; then \
		echo "$(RED)❌ Release-Build erfordert einen Keystore!$(NC)"; \
		echo "   Erwartet: server/signing/keystore.jks"; \
		echo "   Hinweis: Für Development Builds verwende 'make build-extension' statt 'make build-release'$(NC)"; \
		exit 1; \
	fi
	@if ! command -v docker > /dev/null 2>&1; then \
		echo "$(RED)❌ docker nicht gefunden. Installiere Docker.$(NC)"; \
		exit 1; \
	fi
	# Baue Builder-Image falls nicht vorhanden
	@if ! docker image inspect $(BUILDER_IMAGE) > /dev/null 2>&1; then \
		echo "$(YELLOW)🐳 Baue Builder-Image...$(NC)"; \
		docker build -t $(BUILDER_IMAGE) -f $(BUILDER_DOCKERFILE) .; \
	fi
	@mkdir -p /tmp/vscPlugin_m2_cache /tmp/vscPlugin_npm_cache
	@USER_ID=$$(id -u); \
	GROUP_ID=$$(id -g); \
	docker run --rm \
		--user $$USER_ID:$$GROUP_ID \
		-v "$(shell pwd):/workspace" \
		-v /tmp/vscPlugin_m2_cache:/tmp/m2-cache \
		-v /tmp/vscPlugin_npm_cache:/tmp/npm-cache \
		$(BUILDER_IMAGE) \
		sh -c "cp -r /workspace /tmp/build && \
			mkdir -p /tmp/build/server/target && \
			cd /tmp/build/server && \
			mvn install:install-file -Dfile=lib/tyr.tooling.sdk.jar -DgroupId=tyr.tooling -DartifactId=sdk -Dversion=1.0 -Dpackaging=jar -q -Dmaven.repo.local=/tmp/m2-cache && \
			mvn clean package -q -DskipTests -Dskip.signing=false -Dmaven.repo.local=/tmp/m2-cache && \
			cd /tmp/build && \
			export npm_config_cache=/tmp/npm-cache && \
			npm install && \
			npm run compile && \
			npx vsce package && \
			cp /tmp/build/*.vsix /workspace/ && \
			cp /tmp/build/server/target/thyde-lsp-server.jar /workspace/server/"
	@echo ""
	@echo "$(GREEN)✅ Release Build abgeschlossen!$(NC)"
	@echo "   VSIX: thyde-*.vsix"

# Build mit frischem Cache
build-no-cache:
	@echo "$(GREEN)📦 Baue mit frischem Maven Cache...$(NC)"
	@echo ""
	@if ! command -v docker > /dev/null 2>&1; then \
		echo "$(RED)❌ docker nicht gefunden. Installiere Docker.$(NC)"; \
		exit 1; \
	fi
	docker volume rm $(MAVEN_CACHE_VOLUME) 2>/dev/null || true
	docker volume rm $(NPM_CACHE_VOLUME) 2>/dev/null || true
	docker rmi $(BUILDER_IMAGE) 2>/dev/null || true
	docker pull $(MAVEN_IMAGE)
	$(MAKE) build-java
	@echo ""
	@echo "$(GREEN)✅ Build abgeschlossen!$(NC)"

# Alias für build
# (Removed circular dependency - build already depends on build-java)

# Bereinigung
clean:
	@echo "$(YELLOW)🧹 Bereinige Build-Artefakte...$(NC)"
	-rm -rf server/target server/META-INF out/*.js out/extension.js server/thyde-lsp-server.jar *.vsix
	@echo "$(GREEN)✅ Bereinigung abgeschlossen!$(NC)"

clean-all:
	@echo "$(YELLOW)🧹 Bereinige alles (inkl. Docker Volumes und Images)...$(NC)"
	-rm -rf server/target server/META-INF out server/thyde-lsp-server.jar *.vsix
	@if command -v docker > /dev/null 2>&1; then \
		docker volume rm $(MAVEN_CACHE_VOLUME) 2>/dev/null || true; \
		docker volume rm $(NPM_CACHE_VOLUME) 2>/dev/null || true; \
		docker rmi $(BUILDER_IMAGE) 2>/dev/null || true; \
		docker rmi $(MAVEN_IMAGE) 2>/dev/null || true; \
		docker system prune -a -f 2>/dev/null || true; \
	fi
	@echo "$(GREEN)✅ Komplette Bereinigung abgeschlossen!$(NC)"

# Docker-spezifische Ziele
docker-build:
	@echo "$(GREEN)🐳 Baue Docker Builder Image...$(NC)"
	@echo ""
	@if ! command -v docker > /dev/null 2>&1; then \
		echo "$(RED)❌ docker nicht gefunden. Installiere Docker.$(NC)"; \
		exit 1; \
	fi
	docker build -t $(BUILDER_IMAGE) -f $(BUILDER_DOCKERFILE) .
	@echo "$(GREEN)✅ Docker Builder Image gebaut!$(NC)"

docker-up:
	@echo "$(GREEN)🐳 Starte Docker Container...$(NC)"
	@echo ""
	@if ! command -v docker > /dev/null 2>&1; then \
		echo "$(RED)❌ docker nicht gefunden. Installiere Docker.$(NC)"; \
		exit 1; \
	fi
	@mkdir -p server
	# Build as current user
	# Use host temp dir for Maven cache to ensure proper permissions
	@mkdir -p /tmp/vscPlugin_m2_cache
	@USER_ID=$$(id -u); \
	GROUP_ID=$$(id -g); \
	docker run --rm \
		--user $$USER_ID:$$GROUP_ID \
		-v "$(shell pwd)/server:/workspace/server" \
		-v /tmp/vscPlugin_m2_cache:/home/user/.m2 \
		$(MAVEN_IMAGE) \
		sh -c "cd /workspace/server && \
			mvn clean package -q -DskipTests -Dskip.signing=true"

# VS Code Development
vscode: build-extension
	@echo "$(GREEN)🎨 Starte VS Code für Development...$(NC)"
	@echo ""
	@if ! command -v code > /dev/null 2>&1; then \
		echo "$(RED)❌ code (VS Code) nicht gefunden. Installiere VS Code.$(NC)"; \
		exit 1; \
	fi
	@VIX_FILE=$$(ls thyde-*.vsix 2>/dev/null | head -1); \
	if [ -n "$$VIX_FILE" ]; then \
		echo "$(GREEN)📥 Installiere Extension in VS Code...$(NC)"; \
		code --install-extension "$$VIX_FILE"; \
		echo "$(GREEN)✅ Extension geladen! Starte VS Code.$(NC)"; \
		code .; \
	else \
		echo "$(RED)❌ Keine VSIX-Datei gefunden. Build fehlerhaft?$(NC)"; \
		false; \
	fi

# Quick Test
test:
	@echo "$(GREEN)⚡ Schnelltest: Prüfe Build-Artefakte...$(NC)"
	@echo ""
	@if [ -f server/thyde-lsp-server.jar ]; then \
		echo "✅ JAR-Datei: server/thyde-lsp-server.jar"; \
	fi
	@if [ -f out/extension.js ]; then \
		echo "✅ Extension: out/extension.js"; \
	fi
	@VIX_FILES=$$(ls *.vsix 2>/dev/null); \
	if [ -n "$$VIX_FILES" ]; then \
		echo "✅ VSIX Paket(e): $$VIX_FILES"; \
		echo "   Installiere mit: code --install-extension $$(ls *.vsix | head -1)"; \
	else \
		echo "$(YELLOW)⚠️  Kein VSIX Paket gefunden. Führe 'make build-extension' aus.$(NC)"; \
	fi
