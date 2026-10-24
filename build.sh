#!/bin/bash
set -e

echo "🔧 Baue ThyDE Language Server..."

# Java-Server bauen (Fat JAR)
echo "📦 Baue Java-Language-Server (Fat JAR)..."
cd server
mvn clean package -q
cd ..

# JAR in Extension-Verzeichnis kopieren
echo "📁 Kopiere JAR nach server/thyde-lsp-server.jar..."
mkdir -p server
cp server/target/thyde-lsp-server.jar server/thyde-lsp-server.jar

# TypeScript-Extension bauen
echo "🔧 Baue TypeScript-Extension..."
npm run compile

echo "✅ Build abgeschlossen!"
echo "   - Server-JAR: server/thyde-lsp-server.jar"
echo "   - Extension: out/extension.js"
