package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.services.LanguageClient;
import org.thyde.lsp.TyrCompilerProxy;
import org.thyde.lsp.TestResultParser;
import org.thyde.lsp.TestResultParser.TestCase;
import tyr.tooling.sdk.ast.*;
import tyr.tooling.sdk.ast.ScopeMember;
import tyr.tooling.sdk.ast.NamedMember;
import tyr.tooling.sdk.ast.TopLevelNode;
import ogss.common.java.api.Mode;
import ogss.common.java.api.OGSSException;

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
    
    /**
     * Information about a test extracted from AAST
     */
    public static class AASTTestInfo {
        public final String testName;
        public final String fullName; // package.Type.testName
        public final int startLine;
        public final int startColumn;
        public final int endLine;
        public final int endColumn;
        
        public AASTTestInfo(String testName, String fullName, int startLine, int startColumn, int endLine, int endColumn) {
            this.testName = testName;
            this.fullName = fullName;
            this.startLine = startLine;
            this.startColumn = startColumn;
            this.endLine = endLine;
            this.endColumn = endColumn;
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
            
            // Finde alle Test-Positionen aus dem Text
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
            
            // Führe tyr test mit JUnit XML und AAST Ausgabe aus
            // Verwende das Verzeichnis der Datei als Projektpfad
            Path filePath = Paths.get(new java.net.URI(uri));
            Path projectPath = findProjectRoot(filePath);
            
            if (projectPath == null) {
                System.err.println("[WARN] Projektverzeichnis nicht gefunden für: " + uri);
                cleanupTempDirectory(tempXmlDir);
                return;
            }
            
            // Build the command with AAST flag
            List<String> command = new ArrayList<>();
            command.add(TyrCompilerProxy.getTyrExecutable());
            command.add("test");
            command.add("--AAST");
            command.add("-x=" + xmlDirPath);
            command.add("-P=" + projectPath.toString());
            command.add("-s"); // Silent mode
            
            java.lang.Process process = new java.lang.ProcessBuilder(command).redirectErrorStream(true).start();
            
            String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            int exitCode = process.waitFor();
            
            System.err.println("[INFO] Testausführung abgeschlossen mit Exit-Code: " + exitCode + " für " + uri);
            if (output != null && !output.trim().isEmpty()) {
                System.err.println("[DEBUG] Process output: " + output.trim());
            }
            
            // Extract test information from AAST files
            // Try to find AAST files in the XML directory first, then in the project directory
            List<AASTTestInfo> aastTestInfos = extractTestsFromAAST(tempXmlDir, uri);
            if (aastTestInfos.isEmpty()) {
                // Try project directory
                aastTestInfos = extractTestsFromAAST(projectPath, uri);
            }
            System.err.println("[INFO] Aus AAST extrahierte Tests: " + aastTestInfos.size());
            
            // Lese alle JUnit XML Dateien aus dem temporären Verzeichnis
            List<String> xmlContents = new ArrayList<>();
            boolean xmlDirExists = Files.exists(tempXmlDir);
            
            if (xmlDirExists) {
                try (var files = Files.list(tempXmlDir)) {
                    files.filter(p -> p.toString().endsWith(".xml"))
                        .forEach(p -> {
                            try {
                                String xmlContent = Files.readString(p);
                                xmlContents.add(xmlContent);
                                System.err.println("[DEBUG] XML-Datei gelesen: " + p.getFileName() + " (" + xmlContent.length() + " Bytes)");
                            } catch (IOException e) {
                                System.err.println("[ERROR] Konnte XML-Datei nicht lesen: " + p.getFileName() + ": " + e.getMessage());
                            }
                        });
                } catch (IOException e) {
                    System.err.println("[ERROR] Fehler beim Lesen des Temp-Verzeichnisses: " + e.getMessage());
                }
            }
            
            // Prüfe ob XML in stdout ist (Tyr kann XML direkt ausgeben)
            if (xmlContents.isEmpty() && output != null && !output.isEmpty()) {
                if (output.contains("<?xml") || output.contains("<testsuite")) {
                    System.err.println("[INFO] XML-Ausgabe in Process-Output gefunden");
                    xmlContents.add(output);
                }
            }
            
            // Logge Zusammenfassung
            if (xmlContents.isEmpty() && xmlDirExists) {
                System.err.println("[WARN] Keine XML-Dateien im Verzeichnis " + tempXmlDir + " gefunden");
            }
            System.err.println("[INFO] Gefundene XML-Dateien: " + xmlContents.size() + ", Testergebnisse werden geparst...");
            
            // Parst alle Testergebnisse
            List<TestCase> allTestCases = new ArrayList<>();
            for (String xmlContent : xmlContents) {
                allTestCases.addAll(TestResultParser.parseTestResults(xmlContent, projectPath.toString()));
            }
            
            System.err.println("[INFO] Gefundene Testergebnisse: " + allTestCases.size());
            
            // Match AAST test information with XML test results using SLOCs
            // Create a map from test name to TestCase for easier lookup
            Map<String, TestCase> testCaseMap = new HashMap<>();
            for (TestCase testCase : allTestCases) {
                testCaseMap.put(testCase.getFullName(), testCase);
                testCaseMap.put(testCase.className + "." + testCase.name, testCase);
                testCaseMap.put(testCase.name, testCase);
            }
            
            // Verarbeite Testergebnisse und erstelle Diagnostics
            // Use AAST information to get accurate positions
            List<Diagnostic> diagnostics = createDiagnosticsFromAAST(uri, text, aastTestInfos, testCaseMap);
            
            // Falls keine Testergebnisse da sind, aber Tests gefunden wurden,
            // erstelle Diagnostics mit Status "Unbekannt" für visuelles Feedback
            if (diagnostics.isEmpty() && !testPositions.isEmpty() && allTestCases.isEmpty()) {
                System.err.println("[INFO] Erstelle Unbekannt-Diagnostics für " + testPositions.size() + " Tests ohne Ergebnisse");
                for (TestPosition testPos : testPositions) {
                    Diagnostic diagnostic = new Diagnostic();
                    
                    // Position: die gesamte Test-Zeile
                    String docText = documentCache.get(uri);
                    String lineContent = "";
                    if (docText != null) {
                        String[] allLines = docText.split("\n");
                        if (testPos.line < allLines.length) {
                            lineContent = allLines[testPos.line];
                        }
                    }
                    
                    int lineLength = lineContent != null ? lineContent.length() : 80;
                    
                    Range range = new Range(
                        new org.eclipse.lsp4j.Position(testPos.line, 0),
                        new org.eclipse.lsp4j.Position(testPos.line, lineLength)
                    );
                    diagnostic.setRange(range);
                    
                    diagnostic.setMessage("Test: " + testPos.testName + " (Ergebnis unbekannt - Tests wurden nicht ausgeführt)");
                    diagnostic.setSeverity(DiagnosticSeverity.Warning);
                    diagnostic.setSource("Tyr Test");
                    diagnostic.setCode("TEST_UNKNOWN");
                    
                    diagnostics.add(diagnostic);
                }
            }
            
            // Sende Diagnostics an Client (auch wenn leer, um alte Diagnostics zu löschen)
            client.publishDiagnostics(new PublishDiagnosticsParams(uri, diagnostics));
            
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
    protected List<TestPosition> findTestPositions(String uri, String text) {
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
     * Versucht, Testpositionen mit Testergebnissen zu matchen
     */
    private List<Diagnostic> createDiagnosticsForTests(String uri, List<TestPosition> testPositions, List<TestCase> testCases) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        
        if (testPositions.isEmpty()) {
            return diagnostics;
        }
        
        if (testCases.isEmpty()) {
            System.err.println("[WARN] Keine Testergebnisse zum Matchen gefunden für " + testPositions.size() + " Testpositionen");
            return diagnostics;
        }
        
        // Baue eine Map von verschiedenen Testname-Varianten zu Testergebnis
        Map<String, TestCase> testResults = new HashMap<>();
        for (TestCase testCase : testCases) {
            // Vollständiger Name (className.name)
            testResults.put(testCase.getFullName(), testCase);
            // Nur der Testname
            testResults.put(testCase.name, testCase);
            // className.name (redundant mit getFullName)
            testResults.put(testCase.className + "." + testCase.name, testCase);
            // Nur className (für Fallback-Matching)
            testResults.put(testCase.className, testCase);
            // Simple class name (letzter Teil von className)
            String simpleClassName = testCase.className;
            int lastDot = simpleClassName.lastIndexOf('.');
            if (lastDot >= 0) {
                simpleClassName = simpleClassName.substring(lastDot + 1);
            }
            testResults.put(simpleClassName + "." + testCase.name, testCase);
        }
        
        // Für jeden Test in der Datei
        for (TestPosition testPos : testPositions) {
            TestCase result = testResults.get(testPos.fullTestName);
            if (result == null) {
                // Versuche mit einfachem Testnamen
                result = testResults.get(testPos.testName);
            }
            
            if (result != null) {
                Diagnostic diagnostic = createDiagnosticForTest(testPos, result, uri);
                if (diagnostic != null) {
                    diagnostics.add(diagnostic);
                }
            } else {
                System.err.println("[WARN] Kein Ergebnis gefunden für Test: " + testPos.fullTestName);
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
            new org.eclipse.lsp4j.Position(testPos.line, 0),
            new org.eclipse.lsp4j.Position(testPos.line, lineLength)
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
     * Create diagnostics from AAST test information and test results
     */
    private List<Diagnostic> createDiagnosticsFromAAST(String uri, String text, 
            List<AASTTestInfo> aastTestInfos, Map<String, TestCase> testCaseMap) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        
        if (aastTestInfos.isEmpty()) {
            System.err.println("[WARN] Keine Test-Informationen aus AAST extrahiert");
            return diagnostics;
        }
        
        // Get the file text for line length calculation
        String[] lines = text.split("\n");
        
        for (AASTTestInfo testInfo : aastTestInfos) {
            System.err.println("[DEBUG] AAST Test: " + testInfo.testName + " at line " + testInfo.startLine);
            
            // Find matching test result from XML
            TestCase testCase = null;
            
            // Try various name formats
            String[] possibleNames = {
                testInfo.fullName,
                testInfo.testName
            };
            
            for (String name : possibleNames) {
                testCase = testCaseMap.get(name);
                if (testCase != null) {
                    break;
                }
            }
            
            // Create diagnostic based on AAST position
            Diagnostic diagnostic = new Diagnostic();
            
            // Adjust line numbers (AAST is 1-indexed, LSP is 0-indexed)
            int startLine = Math.max(0, testInfo.startLine - 1);
            int endLine = Math.max(0, testInfo.endLine - 1);
            int startChar = Math.max(0, testInfo.startColumn - 1);
            int endChar = Math.max(0, testInfo.endColumn - 1);
            
            // Make sure we don't go past the end of the file
            if (startLine >= lines.length) {
                startLine = lines.length - 1;
            }
            if (endLine >= lines.length) {
                endLine = lines.length - 1;
            }
            
            // Get the line content for character length
            String startLineContent = lines[startLine];
            int startLineLength = startLineContent != null ? startLineContent.length() : 0;
            
            if (endChar > startLineLength) {
                endChar = startLineLength;
            }
            
            Range range = new Range(
                new org.eclipse.lsp4j.Position(startLine, startChar),
                new org.eclipse.lsp4j.Position(endLine, endChar)
            );
            diagnostic.setRange(range);
            
            // Set message and severity based on test result
            String message;
            DiagnosticSeverity severity;
            String code;
            
            if (testCase != null) {
                if (testCase.skipped) {
                    message = "Test skipped: " + testCase.getDisplayName();
                    severity = DiagnosticSeverity.Information;
                    code = "TEST_SKIPPED";
                } else if (testCase.success) {
                    message = "Test passed: " + testCase.getDisplayName();
                    severity = DiagnosticSeverity.Information;
                    code = "TEST_PASSED";
                } else if (testCase.errorMessage != null) {
                    message = "Test failed (Error): " + testCase.getDisplayName() + 
                             " - " + truncateMessage(testCase.errorMessage, 100);
                    severity = DiagnosticSeverity.Error;
                    code = "TEST_FAILED";
                } else if (testCase.failureMessage != null) {
                    message = "Test failed (Failure): " + testCase.getDisplayName() + 
                             " - " + truncateMessage(testCase.failureMessage, 100);
                    severity = DiagnosticSeverity.Error;
                    code = "TEST_FAILED";
                } else {
                    message = "Test failed: " + testCase.getDisplayName();
                    severity = DiagnosticSeverity.Error;
                    code = "TEST_FAILED";
                }
            } else {
                // No test result found, show as unknown
                message = "Test: " + testInfo.testName + " (Ergebnis unbekannt - Tests wurden nicht ausgeführt)";
                severity = DiagnosticSeverity.Warning;
                code = "TEST_UNKNOWN";
            }
            
            diagnostic.setMessage(message);
            diagnostic.setSeverity(severity);
            diagnostic.setSource("Tyr Test");
            diagnostic.setCode(code);
            
            diagnostics.add(diagnostic);
        }
        
        return diagnostics;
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
     * Versucht, den Modulpfad aus dem Dateisystempfad zu extrahieren
     * Liest die package.draupnir Datei, um den Paketnamen zu erhalten
     */
    protected String extractClassNameFromUri(String uri) {
        try {
            Path path = Paths.get(new java.net.URI(uri));
            String fileName = path.getFileName().toString();
            
            if (fileName.endsWith(".tyr")) {
                fileName = fileName.substring(0, fileName.length() - 4);
            }
            
            // Finde das Projektverzeichnis
            Path projectRoot = findProjectRoot(path);
            
            // Versuche, die Paketnamen aus package.draupnir zu lesen
            String packageName = null;
            if (projectRoot != null) {
                packageName = readPackageNameFromDraupnir(projectRoot);
            }
            
            // Baue den relativen Pfad vom Projektverzeichnis zur Datei
            if (projectRoot != null && !projectRoot.equals(path.getParent())) {
                Path relativePath = projectRoot.relativize(path);
                String relativePathStr = relativePath.toString();
                
                // Entferne .tyr Extension
                if (relativePathStr.endsWith(".tyr")) {
                    relativePathStr = relativePathStr.substring(0, relativePathStr.length() - 4);
                }
                
                // Ersetze Dateisystem-Trenner durch Punkte
                String relativeClassName = relativePathStr.replace('/', '.').replace('\\', '.');
                
                // Entferne leere Teile
                relativeClassName = relativeClassName.replaceAll("\\.+", ".").replaceAll("^\\.", "").replaceAll("\\.$", "");
                
                // Wenn wir einen Paketnamen aus package.draupnir haben, verwende ihn
                if (packageName != null && !packageName.isEmpty()) {
                    // Ersetze die src-Pfade durch den Paketnamen
                    // Wenn src=src ist, dann ist der relative Pfad src/Datei.tyr
                    // und wir wollen Paketname.Datei
                    
                    // Entferne den src-Präfix, wenn vorhanden
                    String classNameWithoutSrc = relativeClassName;
                    if (classNameWithoutSrc.startsWith("src.")) {
                        classNameWithoutSrc = classNameWithoutSrc.substring(4);
                    } else if (classNameWithoutSrc.startsWith("src/")) {
                        classNameWithoutSrc = classNameWithoutSrc.substring(4);
                    }
                    
                    // Kombiniere Paketname mit dem Dateipfad
                    if (!classNameWithoutSrc.isEmpty()) {
                        return packageName + "." + classNameWithoutSrc;
                    } else {
                        return packageName;
                    }
                }
                
                // Fallback: Verwende den relativen Pfad als Klassennamen
                if (!relativeClassName.isEmpty()) {
                    return relativeClassName;
                }
            }
            
            // Fallback: nur der Dateiname
            return fileName;
        } catch (Exception e) {
            System.err.println("[ERROR] Fehler beim Extrahieren des Klassennamens: " + e.getMessage());
            return null;
        }
    }
    
    /**
     * Liest den Paketnamen aus der package.draupnir Datei
     * Format: src=<src_dir>\nname=<package_name>\n
     */
    private String readPackageNameFromDraupnir(Path projectRoot) {
        Path packageFile = projectRoot.resolve("package.draupnir");
        if (!Files.exists(packageFile)) {
            return null;
        }
        
        try {
            List<String> lines = Files.readAllLines(packageFile);
            for (String line : lines) {
                line = line.trim();
                if (line.startsWith("name=") || line.startsWith("name =")) {
                    String[] parts = line.split("=", 2);
                    if (parts.length == 2) {
                        String name = parts[1].trim();
                        if (!name.isEmpty()) {
                            return name;
                        }
                    }
                }
            }
        } catch (IOException e) {
            System.err.println("[WARN] Konnte package.draupnir nicht lesen: " + e.getMessage());
        }
        
        return null;
    }
    
    /**
     * Extract test information from AAST files in a directory
     * Returns a list of AASTTestInfo objects with SLOCs
     */
    private List<AASTTestInfo> extractTestsFromAAST(Path aasDir, String uri) {
        List<AASTTestInfo> testInfos = new ArrayList<>();
        
        if (!Files.exists(aasDir)) {
            System.err.println("[WARN] AAST Verzeichnis existiert nicht: " + aasDir);
            return testInfos;
        }
        
        try {
            Path filePath = Paths.get(new java.net.URI(uri));
            String fileName = filePath.getFileName().toString();
            
            // Find AAST files in the directory
            try (var files = Files.list(aasDir)) {
                files.filter(p -> p.toString().endsWith(".aast"))
                    .forEach(aastFile -> {
                        try {
                            // Open the AAST file using the SDK
                            OGFile ogFile = OGFile.open(aastFile.toFile(), Mode.Read);
                            
                            // Iterate through all FileNode entities using stream
                            ogFile.FileNodes.stream().forEach(fileNode -> {
                                try {
                                    // Get the file name from the FileNode's position
                                    tyr.tooling.sdk.ast.Position filePos = fileNode.getPos();
                                    if (filePos != null) {
                                        tyr.tooling.sdk.ast.File astFile = filePos.getFile();
                                        if (astFile != null && astFile.getName() != null) {
                                            String astFileName = new java.io.File(astFile.getName()).getName();
                                            
                                            // Check if this AAST file corresponds to our URI
                                            if (astFileName.equals(fileName)) {
                                                // Found the file we're interested in
                                                // Now iterate through all declarations in this file
                                                for (ScopeMember scopeMember : fileNode.getDefs()) {
                                                    // Check if this is a Test
                                                    if (scopeMember instanceof Test) {
                                                        Test test = (Test) scopeMember;
                                                        String testName = test.getName();
                                                        String testFullName = buildFullTestName(test);
                                                        
                                                        // Get SLOC (source location)
                                                        tyr.tooling.sdk.ast.Position pos = test.getPos();
                                                        if (pos != null) {
                                                            long startLine = pos.getBeginLine();
                                                            long startColumn = pos.getBeginColumn();
                                                            long endLine = pos.getEndLine();
                                                            long endColumn = pos.getEndColumn();
                                                            
                                                            testInfos.add(new AASTTestInfo(
                                                                testName, 
                                                                testFullName,
                                                                (int) startLine, 
                                                                (int) startColumn, 
                                                                (int) endLine, 
                                                                (int) endColumn
                                                            ));
                                                        }
                                                    }
                                                    
                                                    // Also check nested declarations (types, etc.)
                                                    if (scopeMember instanceof TopLevelNode) {
                                                        TopLevelNode topLevel = (TopLevelNode) scopeMember;
                                                        extractTestsFromScope(topLevel, "", testInfos);
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } catch (Exception e) {
                                    System.err.println("[DEBUG] Fehler beim Verarbeiten von FileNode: " + e.getMessage());
                                }
                            });
                        } catch (Exception e) {
                            System.err.println("[ERROR] Fehler beim Lesen der AAST-Datei " + aastFile + ": " + e.getMessage());
                        }
                    });
            }
        } catch (IOException | java.net.URISyntaxException e) {
            System.err.println("[ERROR] Fehler beim Durchsuchen des AAST-Verzeichnisses: " + e.getMessage());
        }
        
        return testInfos;
    }
    
    /**
     * Recursively extract tests from a scope
     */
    private void extractTestsFromScope(TopLevelNode scope, String parentName, List<AASTTestInfo> testInfos) {
        if (scope.getDeclarations() == null) {
            return;
        }
        
        for (ScopeMember member : scope.getDeclarations()) {
            if (member instanceof Test) {
                Test test = (Test) member;
                String testName = test.getName();
                String testFullName = parentName + "." + scope.getName() + "." + testName;
                
                tyr.tooling.sdk.ast.Position pos = test.getPos();
                if (pos != null) {
                    testInfos.add(new AASTTestInfo(
                        testName,
                        testFullName,
                        (int) pos.getBeginLine(),
                        (int) pos.getBeginColumn(),
                        (int) pos.getEndLine(),
                        (int) pos.getEndColumn()
                    ));
                }
            } else if (member instanceof TopLevelNode) {
                TopLevelNode nestedScope = (TopLevelNode) member;
                extractTestsFromScope(nestedScope, parentName + "." + scope.getName(), testInfos);
            }
        }
    }
    
    /**
     * Build the full qualified name for a test
     */
    private String buildFullTestName(Test test) {
        // Get the parent node (should be a type/class)
        Node parent = test.getParent();
        StringBuilder fullName = new StringBuilder();
        
        // Build the qualified name by traversing up the parent chain
        Node current = parent;
        while (current != null) {
            if (current instanceof NamedMember) {
                String name = ((NamedMember) current).getName();
                if (name != null && !name.isEmpty()) {
                    if (fullName.length() > 0) {
                        fullName.insert(0, ".");
                    }
                    fullName.insert(0, name);
                }
            }
            current = current.getParent();
        }
        
        if (fullName.length() > 0) {
            fullName.append(".").append(test.getName());
            return fullName.toString();
        } else {
            return test.getName();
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
