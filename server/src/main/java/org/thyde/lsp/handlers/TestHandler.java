package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.services.LanguageClient;
import org.thyde.lsp.CompilerErrorParser;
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
    // Retains test execution output and provides hover for test tokens
    private final TestHoverHandler testHoverHandler = new TestHoverHandler();
    // Serializes test runs per project: tyr shares out.tl/out.aast.sg inside
    // the project directory, so concurrent runs would interfere with each other.
    private final Map<String, Object> projectLocks = new ConcurrentHashMap<>();

    // Matches test declarations: test "name" or test name
    private static final Pattern TEST_DECLARATION_PATTERN = Pattern.compile(
        "\\btest\\s+(?:\"([^\"]+)\"|([A-Za-z_][A-Za-z0-9_]*))"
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

            synchronized (projectLocks.computeIfAbsent(projectPath.toString(), k -> new Object())) {
                runTestsForDocumentLocked(uri, text, filePath, projectPath);
            }
        } catch (Exception e) {
            System.err.println("[ERROR] Error during test execution for " + uri + ": " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * Compiles the project, extracts the document's tests from the AAST and
     * executes every test in its own tyr process. Tests run with --reuse-tl,
     * so compilation is skipped completely and only test lowering and
     * execution run. A crashing test does not prevent the remaining tests
     * in the same class from running.
     */
    private void runTestsForDocumentLocked(String uri, String text, Path filePath, Path projectPath) throws IOException {
        String targetFileName = filePath.getFileName().toString();

        // Compile with AAST output: checks compilation and refreshes the AAST
        // and lowering that the per-test runs subsequently reuse.
        TyrCompilerProxy.CompileResult build = TyrCompilerProxy.buildProject(projectPath.toString());

        List<Diagnostic> allErrors = CompilerErrorParser.parse(build.output, null);
        if (!allErrors.isEmpty() || build.output.contains("[error]")) {
            System.err.println("[INFO] Compilation errors found, skipping test execution");
            List<Diagnostic> compileErrors = CompilerErrorParser.parse(build.output, targetFileName);
            if (!compileErrors.isEmpty()) {
                client.publishDiagnostics(new PublishDiagnosticsParams(uri, compileErrors));
            }
            codeLensCache.put(uri, List.of());
            testHoverHandler.remove(uri);
            return;
        }

        List<AASTTestInfo> aastTestInfos = extractTestsFromAAST(projectPath, uri);
        System.err.println("[INFO] Tests extracted from AAST for " + uri + ": " + aastTestInfos.size());

        if (aastTestInfos.isEmpty()) {
            testStatusCache.put(uri, Map.of());
            codeLensCache.put(uri, List.of());
            testHoverHandler.remove(uri);
            if (onTestsCompleted != null) {
                onTestsCompleted.accept(uri);
            }
            client.publishDiagnostics(new PublishDiagnosticsParams(uri, List.of()));
            return;
        }

        // Erstelle temporäres Verzeichnis für JUnit XML
        Path tempXmlDir = Files.createTempDirectory("thyde-test-results-");

        try {
            Map<String, TestCase> testCaseMap = new HashMap<>();
            Map<String, String> testOutputs = new HashMap<>();
            Map<String, Integer> statusMap = new HashMap<>();

            for (AASTTestInfo testInfo : aastTestInfos) {
                String output;
                try {
                    output = runSingleTest(projectPath, tempXmlDir, testInfo);
                } catch (Exception e) {
                    // A crashing test must not prevent the remaining tests
                    // in the same class from running.
                    System.err.println("[ERROR] Test execution crashed for " + testInfo.fullName
                        + ": " + e.getMessage());
                    output = "";
                }

                // Compilation errors invalidate the whole test run
                if (!CompilerErrorParser.parse(output, null).isEmpty()) {
                    List<Diagnostic> compileErrors = CompilerErrorParser.parse(output, targetFileName);
                    if (!compileErrors.isEmpty()) {
                        client.publishDiagnostics(new PublishDiagnosticsParams(uri, compileErrors));
                    }
                    codeLensCache.put(uri, List.of());
                    testHoverHandler.remove(uri);
                    return;
                }

                // Every run overwrites the same XML files, so collect the
                // results after each individual test run.
                collectTestResults(tempXmlDir, projectPath, testCaseMap);

                TestCase testCase = findTestCase(testCaseMap, testInfo);
                int status;
                if (testCase != null) {
                    if (testCase.skipped) {
                        status = SemanticTokensHandler.T_TEST_SKIP;
                    } else if (testCase.success) {
                        status = SemanticTokensHandler.T_TEST_PASS;
                    } else {
                        status = SemanticTokensHandler.T_TEST_FAIL;
                    }
                } else if (output.contains("Running 0 tests")) {
                    // The test filter matched nothing (e.g. stale AAST)
                    status = SemanticTokensHandler.T_TEST_PENDING;
                } else {
                    // No result: the test crashed or errored without a report
                    status = SemanticTokensHandler.T_TEST_FAIL;
                }
                statusMap.put(testInfo.fullName, status);
                statusMap.put(testInfo.testName, status);

                testOutputs.putAll(TestHoverHandler.parseTestOutput(output));
            }

            testStatusCache.put(uri, statusMap);

            // Retain test regions and execution output for hover display
            List<TestHoverHandler.TestRegion> testRegions = new ArrayList<>();
            for (AASTTestInfo testInfo : aastTestInfos) {
                testRegions.add(new TestHoverHandler.TestRegion(
                    new Range(
                        new org.eclipse.lsp4j.Position(Math.max(0, testInfo.startLine - 1), Math.max(0, testInfo.startColumn - 1)),
                        new org.eclipse.lsp4j.Position(Math.max(0, testInfo.endLine - 1), Math.max(0, testInfo.endColumn - 1))
                    ),
                    testInfo.fullName,
                    testInfo.testName
                ));
            }
            testHoverHandler.update(uri, testRegions, testOutputs, statusMap);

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
    }

    /**
     * Runs a single test in its own tyr process. Tyr test names have the form
     * package.type."test name" and -t is a substring filter, so the test name
     * is quoted in the filter for an exact match.
     */
    private String runSingleTest(Path projectPath, Path xmlDir, AASTTestInfo testInfo)
            throws IOException, InterruptedException {
        String output = executeTestFilter(projectPath, xmlDir, quoteTestName(testInfo.fullName));
        if (output.contains("Running 0 tests")) {
            // Fallback if the AAST full name does not match the tyr name form
            output = executeTestFilter(projectPath, xmlDir, testInfo.testName);
        }
        return output;
    }

    private String executeTestFilter(Path projectPath, Path xmlDir, String filter)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(TyrCompilerProxy.getTyrExecutable());
        command.add("test");
        // Reuse the lowering from the build: only test lowering and
        // execution run, compilation is skipped completely.
        command.add("--reuse-tl");
        command.add("-t=" + filter);
        command.add("-x=" + xmlDir.toString());
        command.add("-P=" + projectPath.toString());
        // No silent mode: the per-test output sections are needed
        // for the hover display of retained test output.

        System.err.println("[INFO] Running test: " + filter);

        java.lang.Process process = TyrCompilerProxy.createProcessBuilder(command).redirectErrorStream(true).start();

        String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        int exitCode = process.waitFor();

        System.err.println("[INFO] Test execution (filter " + filter + ") completed with exit code: " + exitCode);
        return output;
    }

    /** Quotes the test name segment: package.Type.testName → package.Type."testName" */
    private static String quoteTestName(String fullName) {
        int dot = fullName.lastIndexOf('.');
        if (dot < 0) {
            return "\"" + fullName + "\"";
        }
        return fullName.substring(0, dot + 1) + "\"" + fullName.substring(dot + 1) + "\"";
    }

    /** Parses all JUnit XML files in the directory into the test case map. */
    private void collectTestResults(Path xmlDir, Path projectPath, Map<String, TestCase> testCaseMap) {
        if (!Files.exists(xmlDir)) {
            return;
        }

        try (var files = Files.list(xmlDir)) {
            files.filter(p -> p.toString().endsWith(".xml"))
                .forEach(p -> {
                    try {
                        String xmlContent = Files.readString(p);
                        for (TestCase testCase : TestResultParser.parseTestResults(xmlContent, projectPath.toString())) {
                            testCaseMap.put(testCase.getFullName(), testCase);
                            testCaseMap.put(testCase.className + "." + testCase.name, testCase);
                            testCaseMap.put(testCase.name, testCase);
                        }
                    } catch (IOException e) {
                        System.err.println("[ERROR] Could not read XML file: " + p.getFileName() + ": " + e.getMessage());
                    }
                });
        } catch (IOException e) {
            System.err.println("[ERROR] Could not list XML directory: " + e.getMessage());
        }
    }

    private TestCase findTestCase(Map<String, TestCase> testCaseMap, AASTTestInfo testInfo) {
        TestCase testCase = testCaseMap.get(testInfo.fullName);
        if (testCase == null) {
            testCase = testCaseMap.get(testInfo.testName);
        }
        return testCase;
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
     * Returns hover information with retained test execution output if the
     * position lies within a test, otherwise {@code null}.
     */
    public Hover hover(String uri, org.eclipse.lsp4j.Position position) {
        return testHoverHandler.hover(uri, position);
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
     * Parse compile errors from tyr output using the shared parser.
     */
    /**
     * Sets the status of all tests declared in the cached document text.
     * Used to reflect the lifecycle: pending (grey) on change, compiled
     * (yellow) after a successful compilation, and pass/fail/skip after a run.
     */
    public void markTests(String uri, int status) {
        String text = documentCache.get(uri);
        if (text == null) {
            return;
        }
        Map<String, Integer> statusMap = testStatusCache.computeIfAbsent(uri, k -> new ConcurrentHashMap<>());
        Matcher matcher = TEST_DECLARATION_PATTERN.matcher(text);
        while (matcher.find()) {
            String name = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            statusMap.put(name, status);
        }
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
        testHoverHandler.remove(uri);
    }
}
