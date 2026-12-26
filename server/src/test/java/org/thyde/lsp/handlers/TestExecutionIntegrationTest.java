package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.CodeLens;
import org.eclipse.lsp4j.CodeLensParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.HoverParams;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.thyde.lsp.ThydeLanguageServer;
import org.thyde.lsp.TyrCompilerProxy;
import tyr.tooling.sdk.ast.OGFile;
import ogss.common.java.api.Mode;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for the complete Tyr test execution path.
 * These tests require the real {@code tyr} executable on PATH.
 */
public class TestExecutionIntegrationTest {
    private static final long TYR_TIMEOUT_SECONDS = 60;

    @TempDir
    Path tempDir;

    @Test
    public void tyrTestGeneratesReadableAASTAndJUnitXml() throws Exception {
        Path projectDir = copyConformanceProject();
        Path xmlDir = Files.createDirectories(tempDir.resolve("xml"));

        ProcessResult result = runTyr(projectDir, xmlDir);

        assertEquals(0, result.exitCode, "tyr test failed:\n" + result.output);
        Path aastFile = projectDir.resolve("out.aast.sg");
        assertTrue(Files.exists(aastFile), "tyr did not generate out.aast.sg");

        try (Stream<Path> xmlFiles = Files.list(xmlDir)) {
            assertTrue(xmlFiles.anyMatch(path -> path.toString().endsWith(".xml")),
                "tyr did not generate JUnit XML output");
        }

        OGFile ogFile = OGFile.open(aastFile.toFile(), Mode.Read);
        assertTrue(ogFile.Tests.stream().anyMatch(test -> "use".equals(test.getName())),
            "The generated AAST does not contain the 'use' test");
    }

    @Test
    public void didOpenRunsTestsAndCreatesCodeLens() throws Exception {
        Path projectDir = copyConformanceProject();
        Path testFile = projectDir.resolve("src/mar.tyr");
        String uri = testFile.toUri().toString();
        String text = Files.readString(testFile);

        AtomicReference<PublishDiagnosticsParams> diagnostics = new AtomicReference<>();
        org.thyde.lsp.ThydeLanguageClient client = (org.thyde.lsp.ThydeLanguageClient) Proxy.newProxyInstance(
            org.thyde.lsp.ThydeLanguageClient.class.getClassLoader(),
            new Class<?>[]{org.thyde.lsp.ThydeLanguageClient.class},
            (proxy, method, args) -> {
                if ("publishDiagnostics".equals(method.getName())) {
                    diagnostics.set((PublishDiagnosticsParams) args[0]);
                }
                return null;
            }
        );

        ThydeLanguageServer server = new ThydeLanguageServer();
        server.connect(client);

        InitializeParams initializeParams = new InitializeParams();
        initializeParams.setInitializationOptions(Map.of("autoExecuteTests", true));
        server.initialize(initializeParams).get(5, TimeUnit.SECONDS);

        server.didOpen(new DidOpenTextDocumentParams(
            new TextDocumentItem(uri, "tyr", 1, text)
        ));

        List<? extends CodeLens> lenses = awaitCodeLenses(server, uri, diagnostics);

        assertEquals(1, lenses.size(), "Expected one CodeLens for the 'use' test");
        assertTrue(lenses.get(0).getCommand().getTitle().contains("Passed: use"),
            "Expected a passing test CodeLens, got: " + lenses.get(0).getCommand().getTitle());

        int testLine = -1;
        String[] lines = text.split("\n");
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].contains("test \"use\"")) {
                testLine = i;
                break;
            }
        }
        assertTrue(testLine >= 0, "test declaration not found in " + testFile);

        Hover hover = server.hover(new HoverParams(
            new TextDocumentIdentifier(uri), new Position(testLine, 8)
        )).get(5, TimeUnit.SECONDS);
        assertNotNull(hover, "Expected hover with retained output for test 'use'");
        String markdown = hover.getContents().getRight().getValue();
        assertTrue(markdown.contains("use"), "Hover should name the test: " + markdown);
        assertTrue(markdown.contains("Passed"), "Hover should show test status: " + markdown);
    }

    @Test
    public void crashedTestDoesNotPreventOtherTestsInSameClass() throws Exception {
        Path projectDir = tempDir.resolve("crash-test");
        Files.createDirectories(projectDir.resolve("src"));
        String packageFile = Files.readString(
            Path.of("../test-projects/conformance-test/package.draupnir").toAbsolutePath().normalize());
        Files.writeString(projectDir.resolve("package.draupnir"),
            packageFile.replace("conformance-test", "crash-test"));

        Path testFile = projectDir.resolve("src/mar.tyr");
        // "a-crash" sorts before "after": a whole-project tyr run would hit
        // the crashing test first. boom() recurses until sleipnir segfaults.
        String text = "type T {\n"
            + "  type def boom() : int = boom()\n"
            + "\n"
            + "  test \"a-crash\" {\n"
            + "    1 == boom()\n"
            + "  }\n"
            + "\n"
            + "  test \"after\" {\n"
            + "    1 == 1\n"
            + "  }\n"
            + "}\n";
        Files.writeString(testFile, text);

        String uri = testFile.toUri().toString();

        AtomicReference<PublishDiagnosticsParams> diagnostics = new AtomicReference<>();
        org.thyde.lsp.ThydeLanguageClient client = (org.thyde.lsp.ThydeLanguageClient) Proxy.newProxyInstance(
            org.thyde.lsp.ThydeLanguageClient.class.getClassLoader(),
            new Class<?>[]{org.thyde.lsp.ThydeLanguageClient.class},
            (proxy, method, args) -> {
                if ("publishDiagnostics".equals(method.getName())) {
                    diagnostics.set((PublishDiagnosticsParams) args[0]);
                }
                return null;
            }
        );

        ThydeLanguageServer server = new ThydeLanguageServer();
        server.connect(client);

        InitializeParams initializeParams = new InitializeParams();
        initializeParams.setInitializationOptions(Map.of("autoExecuteTests", true));
        server.initialize(initializeParams).get(5, TimeUnit.SECONDS);

        server.didOpen(new DidOpenTextDocumentParams(
            new TextDocumentItem(uri, "tyr", 1, text)
        ));

        List<? extends CodeLens> lenses = awaitCodeLenses(server, uri, diagnostics);

        assertEquals(2, lenses.size(), "Expected one CodeLens per test");
        String titles = lenses.stream()
            .map(lens -> lens.getCommand().getTitle())
            .reduce("", (a, b) -> a + " | " + b);
        assertTrue(titles.contains("Failed: a-crash"),
            "Crashed test should be marked as failed: " + titles);
        assertTrue(titles.contains("Passed: after"),
            "The crash must not prevent the other test from running: " + titles);
    }

    @Test
    public void testExecutionReusesPersistedTl() throws Exception {
        Path projectDir = copyConformanceProject();
        Path xmlDir = Files.createDirectories(tempDir.resolve("xml-reuse"));

        // Same compilation step the language server performs before testing
        TyrCompilerProxy.CompileResult build = TyrCompilerProxy.buildProject(projectDir.toString());
        // tyr build exits 1 when the package defines no entry point even
        // though compilation succeeded, so check the output instead.
        assertFalse(build.output.contains("[error]"), "tyr build reported errors:\n" + build.output);

        // The lowering must be persisted inside the project, otherwise
        // --reuse-tl cannot reuse it and every test run recompiles from scratch.
        Map<Path, TlSnapshot> tlBefore = snapshotTlFiles(projectDir);
        assertFalse(tlBefore.isEmpty(),
            "No TL file found in the project after tyr build; --reuse-tl would recompile on every test run. Project contents: "
                + java.util.Arrays.toString(projectDir.toFile().list()));

        // Run one test exactly like TestHandler does
        ProcessResult test = runTyrCommand(projectDir, List.of(
            "test", "--reuse-tl",
            "-t=conformance-test.T.\"use\"",
            "-x=" + xmlDir,
            "-P=" + projectDir));
        assertEquals(0, test.exitCode(), "tyr test failed:\n" + test.output());
        assertTrue(test.output().contains("test use"), "The filtered test did not run:\n" + test.output());

        Map<Path, TlSnapshot> tlAfter = snapshotTlFiles(projectDir);
        assertEquals(tlBefore, tlAfter,
            "Test execution did not reuse the persisted TL file (it was rewritten or removed)");
    }

    /** A TL file's content and modification time, for reuse detection. */
    private record TlSnapshot(String content, long modifiedMillis) {
    }

    /** Maps each TL file in the project directory to its content and modification time. */
    private Map<Path, TlSnapshot> snapshotTlFiles(Path projectDir) throws Exception {
        Map<Path, TlSnapshot> result = new java.util.HashMap<>();
        try (Stream<Path> files = Files.list(projectDir)) {
            for (Path p : files.filter(f -> f.getFileName().toString().endsWith(".tl")).toList()) {
                result.put(p, new TlSnapshot(
                    new String(Files.readAllBytes(p), StandardCharsets.ISO_8859_1),
                    Files.getLastModifiedTime(p).toMillis()));
            }
        }
        return result;
    }

    private ProcessResult runTyrCommand(Path projectDir, List<String> args) throws Exception {
        List<String> command = new java.util.ArrayList<>();
        command.add(TyrCompilerProxy.getTyrExecutable());
        command.addAll(args);
        Process process = TyrCompilerProxy.createProcessBuilder(command)
            .directory(projectDir.toFile())
            .redirectErrorStream(true)
            .start();

        boolean finished = process.waitFor(TYR_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
        }
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(finished, "tyr timed out after " + TYR_TIMEOUT_SECONDS + " seconds:\n" + output);
        return new ProcessResult(process.exitValue(), output);
    }

    private Path copyConformanceProject() throws Exception {
        Path sourceProject = Path.of("../test-projects/conformance-test").toAbsolutePath().normalize();
        assertTrue(Files.exists(sourceProject.resolve("src/mar.tyr")),
            "Conformance test project not found: " + sourceProject);

        Path projectDir = tempDir.resolve("conformance-test");
        Files.createDirectories(projectDir.resolve("src"));
        Files.copy(sourceProject.resolve("package.draupnir"), projectDir.resolve("package.draupnir"));
        Files.copy(sourceProject.resolve("src/mar.tyr"), projectDir.resolve("src/mar.tyr"));
        return projectDir;
    }

    private ProcessResult runTyr(Path projectDir, Path xmlDir) throws Exception {
        Process process = TyrCompilerProxy.createProcessBuilder(List.of(
            TyrCompilerProxy.getTyrExecutable(),
            "test",
            "--AAST",
            "-x=" + xmlDir,
            "-P=" + projectDir,
            "-s"
        ))
            .directory(projectDir.toFile())
            .redirectErrorStream(true)
            .start();

        boolean finished = process.waitFor(TYR_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
        }
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(finished, "tyr test timed out after " + TYR_TIMEOUT_SECONDS + " seconds:\n" + output);
        return new ProcessResult(process.exitValue(), output);
    }

    private List<? extends CodeLens> awaitCodeLenses(
        ThydeLanguageServer server,
        String uri,
        AtomicReference<PublishDiagnosticsParams> diagnostics
    ) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TYR_TIMEOUT_SECONDS);
        while (System.nanoTime() < deadline) {
            List<? extends CodeLens> lenses = server.codeLens(
                new CodeLensParams(new TextDocumentIdentifier(uri))
            ).get(5, TimeUnit.SECONDS);

            if (!lenses.isEmpty()) {
                return lenses;
            }

            PublishDiagnosticsParams params = diagnostics.get();
            if (params != null && !params.getDiagnostics().isEmpty()) {
                fail("Test execution produced diagnostics instead of CodeLenses: "
                    + params.getDiagnostics().get(0).getMessage());
            }
            Thread.sleep(100);
        }

        fail("Timed out waiting for test execution. No CodeLens or compile diagnostics were produced.");
        return List.of();
    }

    private record ProcessResult(int exitCode, String output) {
    }
}
