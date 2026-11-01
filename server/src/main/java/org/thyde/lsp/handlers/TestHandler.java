package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.services.LanguageClient;
import org.thyde.lsp.TyrCompilerProxy;
import org.thyde.lsp.TestResultParser;
import org.thyde.lsp.TestResultParser.TestCase;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/**
 * Handler für Testausführung und Anzeige von Testergebnissen
 */
public class TestHandler {
    private LanguageClient client;
    private final Map<String, String> documentCache = new ConcurrentHashMap<>();
    private static final Pattern TEST_PATTERN = Pattern.compile(
        "test\\s+\"([^\"]+)\""
    );
    
    // Cache für Test-Positionen: URI -> Liste von (Testname, Position, Zeile)
    private final Map<String, List<TestPosition>> testPositionCache = new ConcurrentHashMap<>();
    
    public static class TestPosition {
        public final String testName;
        public final String fullTestName; // inkl. Klasse
        public final int startChar;
        public final int line;
        
        public TestPosition(String testName, String fullTestName, int startChar, int line) {
            this.testName = testName;
            this.fullTestName = fullTestName;
            this.startChar = startChar;
            this.line = line;
        }
    }
    
    public void setClient(LanguageClient client) {
        this.client = client;
    }
    
    /**
     * Führt Tests für ein bestimmtes Dokument aus
     */
    public void runTestsForDocument(String uri, String text, String projectRoot) {
        if (!TyrCompilerProxy.isTyrAvailable()) {
            System.err.println("[INFO] Tyr Compiler nicht verfügbar für Testausführung");
            return;
        }
        
        try {
            // Cache das Dokument
            documentCache.put(uri, text);
            
            // Finde alle Test-Positionen
            List<TestPosition> testPositions = findTestPositions(uri, text);
            if (testPositions.isEmpty()) {
                // Keine Tests in dieser Datei
                System.err.println("[INFO] Keine Tests gefunden in: " + uri);
                return;
            }
            
            System.err.println("[INFO] Führe Tests aus für: " + uri + " (" + testPositions.size() + " Tests gefunden)");
            
            // Erstelle temporäres Verzeichnis für JUnit XML
            Path tempXmlDir = Files.createTempDirectory("thyde-test-results-");
            
            String xmlDirPath = tempXmlDir.toString();
            
            // Führe tyr test mit JUnit XML Ausgabe aus
            // Verwende das Verzeichnis der Datei als Projektpfad
            Path filePath = Paths.get(new java.net.URI(uri));
            Path projectPath = findProjectRoot(filePath);
            
            if (projectPath == null) {
                System.err.println("[WARN] Projektverzeichnis nicht gefunden für: " + uri);
                cleanupTempDirectory(tempXmlDir);
                return;
            }
            
            Process process = new ProcessBuilder(
                TyrCompilerProxy.getTyrExecutable(),
                "test",
                "-x=" + xmlDirPath,
                "-P=" + projectPath.toString(),
                // Silent mode
                "-s",
                // Nur Tests für diese Klasse
                "-t=" + extractClassNameFromUri(uri)
            ).redirectErrorStream(true).start();
            
            String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            int exitCode = process.waitFor();
            
            System.err.println("[INFO] Testausführung abgeschlossen mit Exit-Code: " + exitCode + " für " + uri);
            
            // Lese alle JUnit XML Dateien aus dem temporären Verzeichnis
            List<String> xmlContents = new ArrayList<>();
            try (var files = Files.list(tempXmlDir)) {
                files.filter(p -> p.toString().endsWith(".xml"))
                    .forEach(p -> {
                        try {
                            xmlContents.add(Files.readString(p));
                        } catch (IOException e) {
                            System.err.println("[ERROR] Konnte XML-Datei nicht lesen: " + p);
                        }
                    });
            }
            
            // Parst alle Testergebnisse
            List<TestCase> allTestCases = new ArrayList<>();
            for (String xmlContent : xmlContents) {
                allTestCases.addAll(TestResultParser.parseTestResults(xmlContent, projectPath.toString()));
            }
            
            System.err.println("[INFO] Gefundene Testergebnisse: " + allTestCases.size());
            
            // Verarbeite Testergebnisse und erstelle Diagnostics
            List<Diagnostic> diagnostics = createDiagnosticsForTests(uri, testPositions, allTestCases);
            
            // Sende Diagnostics an Client
            if (!diagnostics.isEmpty()) {
                client.publishDiagnostics(new PublishDiagnosticsParams(uri, diagnostics));
            }
            
            // Bereinigung
            cleanupTempDirectory(tempXmlDir);
            
        } catch (Exception e) {
            System.err.println("[ERROR] Fehler bei Testausführung für " + uri + ": " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    /**
     * Finde alle Test-Positionen in einem Dokument
     */
    private List<TestPosition> findTestPositions(String uri, String text) {
        List<TestPosition> positions = new ArrayList<>();
        String[] lines = text.split("\n");
        
        // Extrahiere Klassenname
        String className = extractClassNameFromUri(uri);
        
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            Matcher matcher = TEST_PATTERN.matcher(line);
            
            while (matcher.find()) {
                String testName = matcher.group(1);
                String fullTestName = className != null ? className + "." + testName : testName;
                positions.add(new TestPosition(testName, fullTestName, matcher.start(), i));
            }
        }
        
        return positions;
    }
    
    /**
     * Erstellt Diagnostics für Testergebnisse
     */
    private List<Diagnostic> createDiagnosticsForTests(String uri, List<TestPosition> testPositions, List<TestCase> testCases) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        
        // Baue eine Map von Testname zu Testergebnis
        Map<String, TestCase> testResults = new HashMap<>();
        for (TestCase testCase : testCases) {
            testResults.put(testCase.getFullName(), testCase);
            testResults.put(testCase.name, testCase);
            testResults.put(testCase.className + "." + testCase.name, testCase);
        }
        
        // Für jeden Test in der Datei
        for (TestPosition testPos : testPositions) {
            TestCase result = testResults.get(testPos.fullTestName);
            if (result != null) {
                Diagnostic diagnostic = createDiagnosticForTest(testPos, result, uri);
                if (diagnostic != null) {
                    diagnostics.add(diagnostic);
                }
            }
        }
        
        return diagnostics;
    }
    
    /**
     * Erstellt ein Diagnostic für ein Testergebnis
     */
    private Diagnostic createDiagnosticForTest(TestPosition testPos, TestCase testCase, String uri) {
        Diagnostic diagnostic = new Diagnostic();
        
        // Position: die gesamte Test-Zeile
        // Wir müssen die Zeilenlänge bestimmen
        String text = documentCache.get(uri);
        String lineContent = "";
        if (text != null) {
            String[] allLines = text.split("\n");
            if (testPos.line < allLines.length) {
                lineContent = allLines[testPos.line];
            }
        }
        
        int lineLength = lineContent != null ? lineContent.length() : 80;
        
        Range range = new Range(
            new Position(testPos.line, 0),
            new Position(testPos.line, lineLength)
        );
        diagnostic.setRange(range);
        
        // Nachricht
        String message;
        DiagnosticSeverity severity;
        
        if (testCase.skipped) {
            message = "Test skipped: " + testCase.getDisplayName();
            severity = DiagnosticSeverity.Information;
        } else if (testCase.success) {
            message = "Test passed: " + testCase.getDisplayName();
            severity = DiagnosticSeverity.Information;
        } else if (testCase.errorMessage != null) {
            message = "Test failed (Error): " + testCase.getDisplayName() + 
                     " - " + truncateMessage(testCase.errorMessage, 100);
            severity = DiagnosticSeverity.Error;
        } else if (testCase.failureMessage != null) {
            message = "Test failed (Failure): " + testCase.getDisplayName() + 
                     " - " + truncateMessage(testCase.failureMessage, 100);
            severity = DiagnosticSeverity.Error;
        } else {
            message = "Test failed: " + testCase.getDisplayName();
            severity = DiagnosticSeverity.Error;
        }
        
        diagnostic.setMessage(message);
        diagnostic.setSeverity(severity);
        diagnostic.setSource("Tyr Test");
        
        // Code für schnelles Erkennen
        if (testCase.success) {
            diagnostic.setCode("TEST_PASSED");
        } else if (testCase.skipped) {
            diagnostic.setCode("TEST_SKIPPED");
        } else {
            diagnostic.setCode("TEST_FAILED");
        }
        
        return diagnostic;
    }
    
    /**
     * Kürzt eine Nachricht
     */
    private String truncateMessage(String message, int maxLength) {
        if (message == null) return "";
        if (message.length() <= maxLength) return message;
        return message.substring(0, maxLength - 3) + "...";
    }
    
    /**
     * Extrahiere den Klassennamen aus der URI
     */
    private String extractClassNameFromUri(String uri) {
        try {
            Path path = Paths.get(new java.net.URI(uri));
            String fileName = path.getFileName().toString();
            
            if (fileName.endsWith(".tyr")) {
                fileName = fileName.substring(0, fileName.length() - 4);
            }
            
            // Baue den Klassennamen aus dem Pfad
            Path parent = path.getParent();
            StringBuilder className = new StringBuilder();
            
            // Gehe nach oben bis wir src finden
            Path current = path;
            List<String> parts = new ArrayList<>();
            
            while (current != null && current.getNameCount() > 0) {
                String name = current.getFileName().toString();
                if (!name.equals("src") && !name.equals(".") && !name.equals("..")) {
                    parts.add(0, name);
                } else if (name.equals("src")) {
                    break;
                }
                current = current.getParent();
            }
            
            // Baue den Klassennamen
            if (!parts.isEmpty()) {
                // Letztes Element ist der Dateiname
                String lastPart = parts.get(parts.size() - 1);
                if (lastPart.endsWith(".tyr")) {
                    parts.set(parts.size() - 1, lastPart.substring(0, lastPart.length() - 4));
                }
                
                // Füge . zwischen die Teile ein
                className.append(String.join(".", parts));
            } else {
                className.append(fileName);
            }
            
            return className.toString();
        } catch (Exception e) {
            System.err.println("[ERROR] Fehler beim Extrahieren des Klassennamens: " + e.getMessage());
            return null;
        }
    }
    
    /**
     * Finde das Projektverzeichnis (das Verzeichnis mit package.draupnir)
     */
    private Path findProjectRoot(Path filePath) {
        Path current = filePath;
        
        while (current != null && current.getNameCount() > 0) {
            // Prüfe, ob package.draupnir existiert
            Path packageFile = current.resolve("package.draupnir");
            if (Files.exists(packageFile)) {
                return current;
            }
            
            // Prüfe, ob es sich um ein Typisches Projektverzeichnis handelt
            Path srcDir = current.resolve("src");
            if (Files.exists(srcDir) && Files.isDirectory(srcDir)) {
                return current;
            }
            
            current = current.getParent();
        }
        
        // Fallback: Verwende das übergeordnete Verzeichnis der Datei
        return filePath.getParent();
    }
    
    /**
     * Löscht das temporäre Verzeichnis rekursiv
     */
    private void cleanupTempDirectory(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        
        try {
            Files.walk(dir)
                .sorted(Comparator.reverseOrder())
                .forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException e) {
                        System.err.println("[WARN] Konnte Datei nicht löschen: " + p);
                    }
                });
        } catch (IOException e) {
            System.err.println("[WARN] Fehler beim Löschen des Temp-Verzeichnisses: " + e.getMessage());
        }
    }
    
    /**
     * Aktualisiert den Dokumenten-Cache
     */
    public void cacheDocument(String uri, String text) {
        documentCache.put(uri, text);
    }
    
    /**
     * Entfernt ein Dokument aus dem Cache
     */
    public void removeDocument(String uri) {
        documentCache.remove(uri);
    }
}
