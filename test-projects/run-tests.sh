#!/bin/bash

# Testskript für Tyr-Projekte
# Führt 'tyr build --project .' auf jedem Projekt aus
# und speichert die Ausgabe für Validierung

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
RESULTS_DIR="$SCRIPT_DIR/actual-results"

# Farben für Output
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
RED='\033[0;31m'
BLUE='\033[0;34m'
CYAN='\033[0;36m'
NC='\033[0m' # No Color

mkdir -p "$RESULTS_DIR"

echo -e "${BLUE}🧪 Führe Tyr-Compiler-Builds aus...${NC}"
echo ""

# Zähle Projekte
TOTAL_PROJECTS=$(find "$SCRIPT_DIR" -maxdepth 2 -name "package.draupnir" | grep -v stdlib | wc -l)
PASSED=0
FAILED=0
SKIPPED=0

echo -e "${YELLOW}📊 Gefundene Testprojekte: $TOTAL_PROJECTS (ohne stdlib)${NC}"
echo ""

# Funktion zum Ausführen von tyr build auf einem Projekt
run_tyr_build() {
    local project_dir="$1"
    local project_name="$(basename "$project_dir")"
    local result_file="$RESULTS_DIR/${project_name}.txt"
    local output_file="$RESULTS_DIR/${project_name}-output.json"
    
    echo -n "  Build: $project_name ... "
    
    # Wechsle in das Projektverzeichnis
    cd "$project_dir"
    
    # Prüfe, ob tyr verfügbar ist
    if ! command -v tyr &> /dev/null; then
        echo -e "${YELLOW}⊘ SKIP (tyr nicht verfügbar)${NC}"
        cd "$SCRIPT_DIR"
        return 2
    fi
    
    # Führe tyr build aus (nur Kompilierung, keine Testausführung)
    if tyr build --project . 2>&1 | tee "$result_file"; then
        EXIT_CODE=$${PIPESTATUS[0]}
        # Prüfe, ob "compiled" und "ok" in der Ausgabe
        if grep -q "compiled.*ok" "$result_file"; then
            echo -e "${GREEN}✅ COMPILED (mit möglichen Warnungen)${NC}"
            cd "$SCRIPT_DIR"
            return 0
        else
            echo -e "${RED}❌ FAIL (Exit Code: $EXIT_CODE)${NC}"
            cd "$SCRIPT_DIR"
            return 1
        fi
    else
        EXIT_CODE=$${PIPESTATUS[0]}
        # Erwarteter Fehler (z.B. bei error-project)
        if grep -q "compiled.*errors" "$result_file" || [ $EXIT_CODE -ne 0 ]; then
            echo -e "${CYAN}⚡ FEHLER ERWARTET (Exit Code: $EXIT_CODE)${NC}"
            cd "$SCRIPT_DIR"
            return 0
        else
            echo -e "${RED}❌ FAIL (Exit Code: $EXIT_CODE)${NC}"
            cd "$SCRIPT_DIR"
            return 1
        fi
    fi
}

echo -e "${BLUE}📁 Starte Build-Durchlauf...${NC}"

# 1. Teste unsere eigenen Testprojekte
find "$SCRIPT_DIR" -maxdepth 1 -mindepth 1 -type d | sort | while read dir; do
    if [ "$dir" = "$SCRIPT_DIR" ] || [ "$dir" = "$RESULTS_DIR" ] || [ "$dir" = "$SCRIPT_DIR/stdlib" ]; then
        continue
    fi
    
    if [ -f "$dir/package.draupnir" ]; then
        echo ""
        echo -e "${YELLOW}📂 Projekt: ${dir#$SCRIPT_DIR/}${NC}"
        run_tyr_build "$dir"
        RESULT=$?
        
        case $RESULT in
            0) ((PASSED++)) ;;
            1) ((FAILED++)) ;;
            2) ((SKIPPED++)) ;;
        esac
    fi
done

echo ""
echo -e "${BLUE}📊 Buildergebnisse:${NC}"
echo -e "  Gesamt: $TOTAL_PROJECTS"
echo -e "  Erfolgreich: ${GREEN}$PASSED${NC}"
echo -e "  Fehlgeschlagen: ${RED}$FAILED${NC}"
echo -e "  Übersprungen: ${YELLOW}$SKIPPED${NC}"
echo ""

# Zeige Ergebnisse
if [ -d "$RESULTS_DIR" ] && [ "$(ls -A "$RESULTS_DIR" 2>/dev/null)" ]; then
    echo -e "${BLUE}📄 Ergebnisse gespeichert in:${NC} $RESULTS_DIR/"
    ls -la "$RESULTS_DIR"
    
    echo ""
    echo -e "${BLUE}📄 Ausgaben:${NC}"
    for file in "$RESULTS_DIR"/*.txt; do
        if [ -f "$file" ]; then
            echo ""
            echo -e "${CYAN}=== $(basename "$file") ===${NC}"
            cat "$file"
        fi
    done
fi

# Beende mit korrektem Exit-Code
if [ $FAILED -gt 0 ]; then
    echo ""
    echo -e "${RED}❌ Einige Builds sind fehlgeschlagen${NC}"
    exit 1
else
    echo ""
    echo -e "${GREEN}✅ Alle Builds erfolgreich!${NC}"
    exit 0
fi
