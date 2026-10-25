# Dockerfile für ThyDE VS Code Extension Build
# Baut den Java Language Server komplett in Docker (ohne Host-Maven oder npm)
# Build-Artefakte werden über Volume-Mounting direkt auf dem Host gespeichert

# =============================================================================
# Single Stage: Java Language Server bauen mit eingebautem Maven
# =============================================================================
FROM maven:3.8.6-openjdk-17 AS builder

WORKDIR /workspace

# Kopiere den gesamten Projekt-Quellcode
COPY . /workspace

# Baue den Java Language Server (Fat JAR mit Shade Plugin)
RUN cd server && \
    mvn clean package -q -DskipTests && \
    cp target/thyde-lsp-server.jar /workspace/server/thyde-lsp-server.jar

# Setze Arbeitsverzeichnis
WORKDIR /workspace

# Standard-Befehl: Zeige Erfolg
CMD ["sh", "-c", "echo '✅ Java Server Build erfolgreich!' && ls -lh /workspace/server/thyde-lsp-server.jar"]
