package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.services.LanguageClient;
import org.thyde.lsp.TyrCompilerProxy;
import org.thyde.lsp.TestResultParser;
import org.thyde.lsp.TestResultParser.TestCase;
import tyr.tooling.sdk.ast.*;
import ogss.common.java.api.Mode;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/**
 * Handler für Testausführung und Anzeige von Testergebnissen.
 * Verwendet das Tyr Tooling SDK zurExtraktion von Test-Informationen aus AAST-Dateien.
 */
public class TestHandler {
    private LanguageClient client;
    private final Map<String, String> documentCache = new ConcurrentHashMap<>();
    private final Map<String, List<CodeLens>> codeLensCache = new ConcurrentHashMap<>();
    // Maps test full name → status token type (36=pending, 37=pass, 38=skip, 39=fail)
    private final Map<String, Map<String, Integer>> testStatusCache = new ConcurrentHashMap<>();
    private volatile boolean autoExecute = true;
    // Callback to trigger semantic token re-push after tests complete
    private java.util.function.Consumer<String> onTestsCompleted;

    // Matches tyr test output: [error] @ <file> from <line>:<col> until <line>:<col>
    private static final Pattern COMPILE_ERROR_PATTERN = Pattern.compile(
        "\\[error\\]\\s+@\\s+(?<file>.+?)\\s+from\\s+(?<startLine>\\d+):(?<startCol>\\d+)\\s+until\\s+(?<endLine>\\d+):(?<endCol>\\d+)"
    );

    public void setAutoExecute(boolean autoExecute) {
        this.autoExecute = autoExecute;
    }

    public boolean isAutoExecute() {
        return autoExecute;
    }

    /**
     * Information about a test extracted from AAST via the SDK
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

    public void setOnTestsCompleted(java.util.function.Consumer<String> callback) {
        this.onTestsCompleted = callback;
    }

    /**
     * Führt Tests für ein bestimmtes Dokument aus.
     * Extrahiert Test-Informationen ausschliesslich über das SDK aus den AAST-Dateien.
     */
    public void runTestsForDocument(String uri, String text, String projectRoot) {
        if (!TyrCompilerProxy.isTyrAvailable()) {
            System.err.println("[INFO] Tyr Compiler not available for test execution");
            return;
        }

        try {
            // Cache das Dokument
            documentCache.put(uri, text);

            Path filePath = Paths.get(new java.net.URI(uri));
            Path projectPath = findProjectRoot(filePath);

            if (projectPath == null) {
                System.err.println("[WARN] Project directory not found for: " + uri);
                return;
            }

            // Erstelle temporäres Verzeichnis für JUnit XML
            Path tempXmlDir = Files.createTempDirectory("thyde-test-results-");

            try {
                // Führe tyr test mit AAST und JUnit XML Ausgabe aus
                List<String> command = new ArrayList<>();
                command.add(TyrCompilerProxy.getTyrExecutable());
                command.add("test");
                command.add("--AAST");
                command.add("-x=" + tempXmlDir.toString());
                command.add("-P=" + projectPath.toString());
                command.add("-s"); // Silent mode

                System.err.println("[INFO] Running tests for project: " + projectPath);

                java.lang.Process process = TyrCompilerProxy.createProcessBuilder(command).redirectErrorStream(true).start();

                String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                int exitCode = process.waitFor();

                System.err.println("[INFO] Test execution completed with exit code: " + exitCode);
                if (output != null && !output.trim().isEmpty()) {
                    System.err.println("[DEBUG] Process output: " + output.trim());
                }

                // Parse compile errors from tyr output
                List<Diagnostic> compileErrors = parseCompileErrors(output, uri);
                if (!compileErrors.isEmpty()) {
                    System.err.println("[INFO] Compilation errors found: " + compileErrors.size());
                    // Publish compile errors and clear test CodeLenses
                    client.publishDiagnostics(new PublishDiagnosticsParams(uri, compileErrors));
                    codeLensCache.put(uri, List.of());
                    return;
                }

                // Compilation succeeded - extract test information from AAST files using the SDK
                // Try project directory first (where tyr generates out.aast.sg)
                List<AASTTestInfo> aastTestInfos = extractTestsFromAAST(projectPath, uri);
                if (aastTestInfos.isEmpty()) {
                    // Fallback: try temp directory
                    aastTestInfos = extractTestsFromAAST(tempXmlDir, uri);
                }
                System.err.println("[INFO] Tests extracted from AAST for " + uri + ": " + aastTestInfos.size());

                // Lese alle JUnit XML Dateien aus dem temporären Verzeichnis
                List<String> xmlContents = new ArrayList<>();

                if (Files.exists(tempXmlDir)) {
                    try (var files = Files.list(tempXmlDir)) {
                        files.filter(p -> p.toString().endsWith(".xml"))
                            .forEach(p -> {
                                try {
                                    String xmlContent = Files.readString(p);
                                    xmlContents.add(xmlContent);
                                } catch (IOException e) {
                                    System.err.println("[ERROR] Could not read XML file: " + p.getFileName() + ": " + e.getMessage());
                                }
                            });
                    }
                }

                // Prüfe ob XML in stdout ist
                if (xmlContents.isEmpty() && output != null && !output.isEmpty()) {
                    if (output.contains("<?xml") || output.contains("<testsuite")) {
                        xmlContents.add(output);
                    }
                }

                System.err.println("[INFO] Found XML files: " + xmlContents.size());

                // Parst alle Testergebnisse
                List<TestCase> allTestCases = new ArrayList<>();
                for (String xmlContent : xmlContents) {
                    allTestCases.addAll(TestResultParser.parseTestResults(xmlContent, projectPath.toString()));
                }

                System.err.println("[INFO] Found test results: " + allTestCases.size());

                // Create a map from test name to TestCase for lookup
                Map<String, TestCase> testCaseMap = new HashMap<>();
                for (TestCase testCase : allTestCases) {
                    testCaseMap.put(testCase.getFullName(), testCase);
                    testCaseMap.put(testCase.className + "." + testCase.name, testCase);
                    testCaseMap.put(testCase.name, testCase);
                }

                // Build test status map: full name → status token type
                Map<String, Integer> statusMap = new HashMap<>();
                for (AASTTestInfo testInfo : aastTestInfos) {
                    TestCase testCase = testCaseMap.get(testInfo.fullName);
                    if (testCase == null) testCase = testCaseMap.get(testInfo.testName);
                    int status;
                    if (testCase == null) {
                        status = SemanticTokensHandler.T_TEST_PENDING;
                    } else if (testCase.skipped) {
                        status = SemanticTokensHandler.T_TEST_SKIP;
                    } else if (testCase.success) {
                        status = SemanticTokensHandler.T_TEST_PASS;
                    } else {
                        status = SemanticTokensHandler.T_TEST_FAIL;
                    }
                    statusMap.put(testInfo.fullName, status);
                    statusMap.put(testInfo.testName, status);
                }
                testStatusCache.put(uri, statusMap);

                // Trigger semantic token re-push so test status colors are applied
                if (onTestsCompleted != null) {
                    onTestsCompleted.accept(uri);
                }

                // Erstelle CodeLenses mit Test-Status (keine Test-Diagnostics)
                List<CodeLens> codeLenses = createCodeLensesFromAAST(uri, text, aastTestInfos, testCaseMap);
                codeLensCache.put(uri, codeLenses);

                // Clear test diagnostics (test status is shown via CodeLens only)
                client.publishDiagnostics(new PublishDiagnosticsParams(uri, List.of()));

            } finally {
                cleanupTempDirectory(tempXmlDir);
            }

        } catch (Exception e) {
            System.err.println("[ERROR] Error during test execution for " + uri + ": " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * Extract test information from AAST files in a directory using the SDK.
     * Filters tests to only those belonging to the file matching the given URI.
     */
    private List<AASTTestInfo> extractTestsFromAAST(Path dir, String uri) {
        List<AASTTestInfo> testInfos = new ArrayList<>();

        if (!Files.exists(dir)) {
            return testInfos;
        }

        try {
            Path filePath = Paths.get(new java.net.URI(uri));
            final String targetFileName = filePath.getFileName().toString();
            final String targetBaseName = targetFileName.endsWith(".tyr")
                ? targetFileName.substring(0, targetFileName.length() - 4)
                : targetFileName;

            try (var files = Files.list(dir)) {
                files.filter(p -> p.toString().endsWith(".aast.sg") || p.toString().endsWith(".aast"))
                    .forEach(aastFile -> {
                        try {
                            OGFile ogFile = OGFile.open(aastFile.toFile(), Mode.Read);

                            // Use the Tests pool from the SDK - this is the correct API
                            ogFile.Tests.stream().forEach(test -> {
                                try {
                                    tyr.tooling.sdk.ast.Position pos = test.getPos();
                                    if (pos == null || pos.getFile() == null || pos.getFile().getName() == null) {
                                        return;
                                    }

                                    String astFileName = new java.io.File(pos.getFile().getName()).getName();
                                    String astBaseName = astFileName.endsWith(".tyr")
                                        ? astFileName.substring(0, astFileName.length() - 4)
                                        : astFileName;

                                    // Only include tests from the file matching our URI
                                    if (!astBaseName.equals(targetBaseName) && !astFileName.equals(targetFileName)) {
                                        return;
                                    }

                                    String testName = test.getName();
                                    String testFullName = buildFullTestName(test);

                                    testInfos.add(new AASTTestInfo(
                                        testName,
                                        testFullName,
                                        (int) pos.getBeginLine(),
                                        (int) pos.getBeginColumn(),
                                        (int) pos.getEndLine(),
                                        (int) pos.getEndColumn()
                                    ));
                                } catch (Exception e) {
                                    System.err.println("[DEBUG] Error processing test: " + e.getMessage());
                                }
                            });
                        } catch (Exception e) {
                            System.err.println("[ERROR] Error reading AAST file " + aastFile + ": " + e.getMessage());
                        }
                    });
            }
        } catch (IOException | java.net.URISyntaxException e) {
            System.err.println("[ERROR] Error scanning AAST directory: " + e.getMessage());
        }

        return testInfos;
    }

    /**
     * Build the full qualified name for a test by traversing the parent chain.
     */
    private String buildFullTestName(Test test) {
        Node parent = test.getParent();
        StringBuilder fullName = new StringBuilder();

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
     * Returns cached CodeLenses for a document. Returns empty list if no tests have been run yet.
     */
    public List<CodeLens> getCodeLenses(String uri) {
        return codeLensCache.getOrDefault(uri, List.of());
    }

    /**
     * Returns test status map for a document: test full name → status token type.
     * Returns empty map if no tests have been run yet.
     */
    public Map<String, Integer> getTestStatuses(String uri) {
        return testStatusCache.getOrDefault(uri, Map.of());
    }

    /**
     * Create CodeLenses from AAST test information and test results.
     * Each lens shows the test status at the test declaration line.
     */
    private List<CodeLens> createCodeLensesFromAAST(String uri, String text,
            List<AASTTestInfo> aastTestInfos, Map<String, TestCase> testCaseMap) {
        List<CodeLens> lenses = new ArrayList<>();

        if (aastTestInfos.isEmpty()) {
            return lenses;
        }

        String[] lines = text.split("\n");

        for (AASTTestInfo testInfo : aastTestInfos) {
            // Find matching test result from XML
            TestCase testCase = null;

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

            // Adjust line numbers (AAST is 1-indexed, LSP is 0-indexed)
            int startLine = Math.max(0, testInfo.startLine - 1);
            int startChar = Math.max(0, testInfo.startColumn - 1);

            if (startLine >= lines.length) startLine = lines.length - 1;
            if (startLine < 0) startLine = 0;

            String startLineContent = lines[startLine];
            int lineLength = startLineContent != null ? startLineContent.length() : 0;

            int endChar = lineLength;
            if (startLineContent != null) {
                int braceIndex = startLineContent.indexOf('{', startChar);
                if (braceIndex >= 0) {
                    endChar = braceIndex;
                }
            }
            if (endChar <= startChar) endChar = startChar + 1;
            if (endChar > lineLength) endChar = lineLength;

            Range range = new Range(
                new org.eclipse.lsp4j.Position(startLine, startChar),
                new org.eclipse.lsp4j.Position(startLine, endChar)
            );

            // Build the lens title based on test status
            String title;
            if (testCase != null) {
                if (testCase.skipped) {
                    title = "$(debug-skip) Skipped: " + testInfo.testName;
                } else if (testCase.success) {
                    title = "$(pass) Passed: " + testInfo.testName;
                } else {
                    title = "$(error) Failed: " + testInfo.testName;
                }
            } else {
                title = "$(play) Run: " + testInfo.testName;
            }

            Command command = new Command(title, "thyde.runTest", List.of(testInfo.fullName));
            lenses.add(new CodeLens(range, command, null));
        }

        return lenses;
    }

    /**
     * Parse compile errors from tyr test output.
     * Format: [error] @ <file> from <line>:<col> until <line>:<col>
     *         [error] <message line 1>
     *         [error] <message line 2>
     *         ...
     * Collects all consecutive [error] lines as the full message.
     */
    private List<Diagnostic> parseCompileErrors(String output, String uri) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        if (output == null || output.isEmpty()) {
            return diagnostics;
        }

        String targetFileName = Paths.get(java.net.URI.create(uri)).getFileName().toString();
        String[] lines = output.split("\n");

        for (int i = 0; i < lines.length; i++) {
            Matcher matcher = COMPILE_ERROR_PATTERN.matcher(lines[i]);
            if (matcher.find()) {
                String file = matcher.group("file");
                int startLine = Integer.parseInt(matcher.group("startLine")) - 1;
                int startCol = Integer.parseInt(matcher.group("startCol")) - 1;
                int endLine = Integer.parseInt(matcher.group("endLine")) - 1;
                int endCol = Integer.parseInt(matcher.group("endCol")) - 1;

                // Only include errors for the current file
                if (!file.endsWith(targetFileName)) {
                    continue;
                }

                // Collect all consecutive [error] lines as the message
                // Preserve indentation: remove [error] prefix and exactly one space
                StringBuilder message = new StringBuilder();
                int j = i + 1;
                while (j < lines.length && lines[j].startsWith("[error]")) {
                    // Stop if we hit another error location pattern
                    if (COMPILE_ERROR_PATTERN.matcher(lines[j]).find()) {
                        break;
                    }
                    String content = lines[j].substring("[error]".length());
                    // Remove exactly one leading space after [error], preserve the rest
                    if (content.startsWith(" ")) {
                        content = content.substring(1);
                    }
                    if (message.length() > 0) {
                        message.append("\n");
                    }
                    message.append(content);
                    j++;
                }

                if (message.length() == 0) {
                    message.append("Compilation error");
                }

                Diagnostic diagnostic = new Diagnostic();
                diagnostic.setRange(new Range(
                    new org.eclipse.lsp4j.Position(Math.max(0, startLine), Math.max(0, startCol)),
                    new org.eclipse.lsp4j.Position(Math.max(0, endLine), Math.max(0, endCol))
                ));
                diagnostic.setMessage(message.toString());
                diagnostic.setSeverity(DiagnosticSeverity.Error);
                diagnostic.setSource("Tyr Compiler");
                diagnostics.add(diagnostic);

                // Skip the consumed message lines
                i = j - 1;
            }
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
     * Finde das Projektverzeichnis (das Verzeichnis mit package.draupnir)
     */
    private Path findProjectRoot(Path filePath) {
        Path current = filePath;

        while (current != null && current.getNameCount() > 0) {
            Path packageFile = current.resolve("package.draupnir");
            if (Files.exists(packageFile)) {
                return current;
            }

            Path srcDir = current.resolve("src");
            if (Files.exists(srcDir) && Files.isDirectory(srcDir)) {
                return current;
            }

            current = current.getParent();
        }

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
                        System.err.println("[WARN] Could not delete file: " + p);
                    }
                });
        } catch (IOException e) {
            System.err.println("[WARN] Error deleting temp directory: " + e.getMessage());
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
        codeLensCache.remove(uri);
        testStatusCache.remove(uri);
    }
}
