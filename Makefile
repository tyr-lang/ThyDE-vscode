# Makefile für ThyDE Plugin
# Ermöglicht einfaches Bauen mit Docker (ohne Host-Maven oder npm)
# Build-Artefakte werden über Volume-Mounting direkt auf dem Host gespeichert

.PHONY: help build build-java build-extension build-and-run clean docker-build docker-up

SHELL := /bin/bash

# Farbcodes
GREEN := \033[0;32m
YELLOW := \033[1;33m
RED := \033[0;31m
NC := \033[0m

# Docker Konfiguration
MAVEN_IMAGE := maven:3-openjdk-17
BUILDER_IMAGE := thyde-builder
BUILDER_DOCKERFILE := Dockerfile.extension
MAVEN_CACHE_VOLUME := vscPlugin_maven_cache
NPM_CACHE_VOLUME := vscPlugin_npm_cache

# Standard-Ziel
help:
	@echo "ThyDE Plugin Makefile (Docker-basiert)"
	@echo "====================================="
	@echo ""
	@echo "📦 Build-Ziele:"
	@echo "  make build           - Baut Java Server mit Docker"
	@echo "  make build-extension - Baut komplette VS Code Extension (.vsix)"
	@echo "  make build-and-run   - Baut Extension und lädt sie in VS Code"
	@echo "  make build-no-cache  - Baut mit frischem Maven Cache"
	@echo ""
	@echo "🧹 Bereinigung:"
	@echo "  make clean           - Löscht Build-Artefakte"
	@echo "  make clean-all       - Löscht alles (inkl. Docker Volumes)"
	@echo ""

# Java Build mit Docker (nur Server)
build: build-java

# Java Build mit Docker (ohne Host-Maven/npm)
build-java:
	@echo "$(GREEN)📦 Baue Java Language Server mit Docker...$(NC)"
	@echo "   (Kein Maven oder npm auf dem Host nötig)"
	@echo ""
	@if ! command -v docker > /dev/null 2>&1; then \
		echo "$(RED)❌ docker nicht gefunden. Installiere Docker.$(NC)"; \
		exit 1; \
	fi
	docker pull $(MAVEN_IMAGE)
	@echo "   Building in Docker..."
	docker run --rm \
		-v "$(shell pwd):/workspace" \
		-v $(MAVEN_CACHE_VOLUME):/root/.m2 \
		$(MAVEN_IMAGE) \
		sh -c "cd /workspace/server && mvn clean package -q -DskipTests"
	@echo "   Copying JAR to root with proper permissions..."
	@cp server/target/thyde-lsp-server.jar server/thyde-lsp-server.jar 2>/dev/null || true
	@chmod 644 server/thyde-lsp-server.jar 2>/dev/null || true
	@echo ""
	@echo "$(GREEN)✅ Build abgeschlossen!$(NC)"
	@echo "   JAR: server/thyde-lsp-server.jar"

# Komplette VS Code Extension bauen (inkl. Java Server + TypeScript + .vsix)
build-extension:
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
	docker run --rm \
		-v "$(shell pwd):/workspace" \
		-v $(MAVEN_CACHE_VOLUME):/root/.m2 \
		-v $(NPM_CACHE_VOLUME):/root/.npm \
		$(BUILDER_IMAGE) \
		sh -c "cd /workspace && \
			npm install && \
			cd server && mvn clean package -q -DskipTests && \
			cd /workspace && \
			cp server/target/thyde-lsp-server.jar server/thyde-lsp-server.jar && \
			npm run compile && \
			npx vsce package"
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
	$(MAKE) build-java
	@echo ""
	@echo "$(GREEN)✅ Build abgeschlossen!$(NC)"

# Alias für build
build-java: build

# Bereinigung
clean:
	@echo "$(YELLOW)🧹 Bereinige Build-Artefakte...$(NC)"
	-rm -rf server/target out/*.js out/extension.js server/thyde-lsp-server.jar *.vsix
	@echo "$(GREEN)✅ Bereinigung abgeschlossen!$(NC)"

clean-all:
	@echo "$(YELLOW)🧹 Bereinige alles (inkl. Docker Volumes)...$(NC)"
	-rm -rf server/target out server/thyde-lsp-server.jar *.vsix
	@if command -v docker > /dev/null 2>&1; then \
		docker volume rm $(MAVEN_CACHE_VOLUME) 2>/dev/null || true; \
		docker volume rm $(NPM_CACHE_VOLUME) 2>/dev/null || true; \
		docker system prune -f 2>/dev/null || true; \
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
	docker run --rm \
		-v "$(shell pwd):/workspace" \
		-v $(MAVEN_CACHE_VOLUME):/root/.m2 \
		$(MAVEN_IMAGE) \
		sh -c "cd /workspace/server && mvn clean package -q -DskipTests && cp target/thyde-lsp-server.jar /workspace/server/thyde-lsp-server.jar"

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
