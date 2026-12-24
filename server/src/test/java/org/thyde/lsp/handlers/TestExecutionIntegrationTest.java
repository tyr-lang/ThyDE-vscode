package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.CodeLens;
import org.eclipse.lsp4j.CodeLensParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.InitializeParams;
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
