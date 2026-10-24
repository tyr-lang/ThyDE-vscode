# ThyDE Testprojekte

Dieser Ordner enthält **tatsächlich getestete** Tyr-Projekte für Integrationstests des Language Servers.
Jedes Projekt ist ein vollständiges Tyr-Projekt mit:
- einer **`package.draupnir`**-Datei (Tyr's Build-System)
- einer oder mehreren `.tyr`-Dateien mit **Top-Level-Definitionen**
- gültiger Modulstruktur

> **✅ Alle Testprojekte wurden mit dem Tyr-Compiler (tyr build) getestet**
> **Datum:** 24. Oktober 2026

## 📁 Projektstruktur

```
test-projects/
├── run-tests.sh                 # Testskript für alle Projekte
├── actual-results/             # Tatsächlich generierte Build-Ausgaben
│   ├── simple-project.txt      # ✅ COMPILED
│   ├── complex-project.txt     # ✅ COMPILED
│   └── error-project.txt       # ⚡ 3 FEHLER (erwartet)
├── simple-project/              # ✅ Valid: Einfache Mathematik-Funktionen
│   ├── package.draupnir         # Projektkonfiguration
│   └── src/
│       └── Math.tyr             # Modul mit Funktionen & Typen
├── complex-project/             # ✅ Valid: Klassen mit Generics
│   ├── package.draupnir
│   └── src/
│       └── Data.tyr            # Klasse mit Generics & Tests
├── error-project/               # ⚡ Invalid: Enthält absichtliche Fehler
│   ├── package.draupnir
│   └── src/
│       └── Invalid.tyr         # Syntax- & Typfehler
└── stdlib/                       # ✅ Referenz: Tyr-Standardbibliothek (behalten)
    └── ...                       # Existierende Tyr-Standardmodule
```

## 🎯 Projektbeschreibungen & Testergebnisse

### 1. `simple-project/` ✅ **ERFOLGREICH GETESTET**
**Zweck:** Testet grundlegende Sprachfeatures

**Inhalt:**
- Einfache Typdefinition (`Math`)
- Typ-Felder (`PI`)
- Funktionen (`add`, `subtract`)
- Testfälle mit korrekter Syntax

**Ergebnis:**
```
--{ compiled }-{ ok }--
```

---

### 2. `complex-project/` ✅ **ERFOLGREICH GETESTET**
**Zweck:** Testet komplexere Sprachfeatures (Generics, Klassen)

**Inhalt:**
- Generische Klasse (`Pair[T, S]`)
- Konstruktor mit Parametern
- Testfälle mit Instanzen

**Ergebnis:**
```
--{ compiled }-{ ok }--
```

---

### 3. `error-project/` ⚡ **ERWARTETE FEHLER GETESTET**
**Zweck:** Testet Fehlererkennung

**Inhalt:**
- Syntaxfehler (unvollständige Funktionsdefinition)
- Typfehler (String zu int Zuweisung)

**Ergebnis:**
```
[error] @ error-project/Invalid.tyr from 13:16 until 13:24
[error] Literal "string" : StringLiteral is not compatible with Integer[32]

[error] @ error-project/Invalid.tyr from 10:3 until 13:24
[error] Method body evaluation of Invalid.broken failed. See previous errors for details.

[error] @ error-project/Invalid.tyr from 10:3 until 13:24
[error] Cannot infer result type because elaboration failed. Recursive functions require explicit type.

--{ compiled }-{ errors: 3 }--
```

**3 Fehler erkannt:**
1. Typ-Inkompatibilität (String → int)
2. Methoden-Body-Auswertungsfehler
3. Typ-Inferenz-Fehler

---

## 📊 Testmatrix

| Projekt | Typ | `package.draupnir` | **Tatsächliches `tyr build` Ergebnis** | Status |
|---------|-----|-------------------|---------------------------------------|--------|
| simple-project | Valid | ✅ | `--{ compiled }-{ ok }--` | ✅ **PASS** |
| complex-project | Valid | ✅ | `--{ compiled }-{ ok }--` | ✅ **PASS** |
| error-project | Invalid | ✅ | `--{ compiled }-{ errors: 3 }--` | ✅ **PASS** (erwartete Fehler) |

---

## 🧪 Tests ausführen

### Manuell (lokal)

```bash
# In das test-projects-Verzeichnis wechseln
cd test-projects

# Alle Projekte testen
./run-tests.sh

# Einzeln testen
cd simple-project
tyr build --project .
```

### Nur Kompilierung (ohne Testausführung)

Da Sleipnir (das Tyr-Backend) in der aktuellen Umgebung nicht ausführbar ist,
wird nur die **Kompilierung** getestet, nicht die **Testausführung**.

```bash
# Nur Kompilierung testen (schneller, keine Sleipnir-Abhängigkeit)
tyr build --project .
```

### Vollständige Testausführung

Falls Sleipnir verfügbar ist:
```bash
tyr test --project .
```

---

## 📝 Wichtige Erkenntnisse aus den Tests

### 1. Korrekte Tyr-Syntax

**✅ Funktioniert:**
```tyr
// package.draupnir
src=src
name=project-name
with tyr.lang  // Wichtig für Standardtypen
```

```tyr
// Typ/Class Definition
class ClassName {
  var field: Type;
  
  new(param: Type) {
    this.field = param;
  }
  
  def method(): ReturnType {
    return value;
  }
  
  test "test name" {
    val obj = new ClassName(value);
    expected == obj.method();
    delete obj;
  }
}
```

**❌ Funktioniert NICHT:**
```tyr
// FALSCH: module-Deklaration
module Math  // ❌ Tyr verwendet keine module-Deklaration

// FALSCH: public type def ohne Kontext
public type def PI: Float = 3.14159  // ❌ Muss in Typ/Class sein

// FALSCH: Funktion ohne Typ/Class
fun add(x: int, y: int): int = x + y  // ❌ Muss in Typ/Class sein
```

### 2. Wichtige Konventionen

1. **Alle Definitionen müssen in einem Typ/Class sein**
   - Keine losen Funktionen oder Variablen
   - Tests müssen innerhalb eines Typs/Class sein

2. **`with tyr.lang` ist essentiell**
   - Ohne diese Abhängigkeit funktionieren Standardtypen (`int`, `String`, etc.) nicht

3. **`new` und `delete` müssen gepaart werden**
   - Memory Management ist manuell in Tyr
   - Jedes `new` sollte ein corresponding `delete` haben

4. **`package.draupnir` Syntax**
   ```
   src=src
   name=project-name
   with dependency1
   with dependency2
   ```

---

## 🔧 Neue Testprojekte hinzufügen

1. **Verzeichnis erstellen:**
   ```bash
   mkdir -p mein-projekt/src
   ```

2. **`package.draupnir` erstellen:**
   ```
   src=src
   name=mein-projekt
   with tyr.lang
   ```

3. **Tyr-Quelldateien erstellen:**
   ```tyr
   class MeinTyp {
     var feld: int;
     
     new(wert: int) {
       this.feld = wert;
     }
     
     def getFeld(): int {
       return this.feld;
     }
     
     test "getFeld funktioniert" {
       val obj = new MeinTyp(42);
       42 == obj.getFeld();
       delete obj;
     }
   }
   ```

4. **Test ausführen:**
   ```bash
   cd mein-projekt
   tyr build --project .
   ```

---

## 🐳 Docker-Integration

Das `docker-compose.yml` enthält einen `tester`-Service, der die Tests ausführt:

```bash
# Tests mit Docker ausführen
docker-compose run --rm tester
```

---

## 📚 Referenzen

- **stdlib/**: Enthält die Tyr-Standardbibliothek mit korrekten Beispielen
- **TYR_LANGUAGE_DESCRIPTION.md**: Vollständige Sprachbeschreibung
- **TYR_CHEAT_SHEET.md**: Schnelsreferenz für Tyr-Syntax

---

## ✅ Zusammenfassung

Alle Testprojekte wurden **tatsächlich mit dem Tyr-Compiler getestet** und produzieren die erwarteten Ergebnisse:

- **2 Projekte** kompilieren erfolgreich ✅
- **1 Projekt** produziert erwartete Fehler ⚡
- **0 Projekte** haben unerwartete Fehler ❌

**Die Testprojekte sind jetzt validiert und können als Grundlage für Integrationstests des Language Servers verwendet werden.**
