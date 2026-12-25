package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.DocumentSymbol;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.thyde.lsp.ThydeLanguageServer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for the documentSymbol LSP endpoint of
 * {@link ThydeLanguageServer}, using the test projects with their
 * checked-in AAST.
 */
public class DocumentSymbolIntegrationTest {

    private static final Path PROJECT = Path.of("../test-projects/conformance-test").toAbsolutePath().normalize();
    private static final Path STDLIB = Path.of("../test-projects/stdlib/test").toAbsolutePath().normalize();

    @Test
    @DisplayName("Server advertises documentSymbolProvider and answers documentSymbol")
    void testServerDocumentSymbol() throws Exception {
        ThydeLanguageServer server = newServer();
        InitializeParams params = new InitializeParams();
        params.setInitializationOptions(Map.of("autoExecuteTests", false));
        InitializeResult result = server.initialize(params).get(5, TimeUnit.SECONDS);
        assertNotNull(result.getCapabilities().getDocumentSymbolProvider());
        assertTrue(result.getCapabilities().getDocumentSymbolProvider().getLeft());

        Path source = PROJECT.resolve("src/mar.tyr");
        String text = Files.readString(source);
        String uri = source.toUri().toString();
        server.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(uri, "tyr", 1, text)));

        List<DocumentSymbol> symbols = documentSymbols(server, uri);
        assertNotNull(find(symbols, "T"),
            "Expected type T from the documentSymbol endpoint");
    }

    @Test
    @DisplayName("Server resolves nested stdlib project root and answers documentSymbol")
    void testServerDocumentSymbolStdlib() throws Exception {
        ThydeLanguageServer server = createServer();

        Path source = STDLIB.resolve("lang/container/iterator/Iterator.tyr");
        String text = Files.readString(source);
        String uri = source.toUri().toString();
        server.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(uri, "tyr", 1, text)));

        List<DocumentSymbol> symbols = documentSymbols(server, uri);
        DocumentSymbol iterator = find(symbols, "Iterator");
        assertNotNull(iterator, "Expected type Iterator from the documentSymbol endpoint, got: " + names(symbols));
        assertNotNull(iterator.getChildren());
        assertEquals(7, iterator.getChildren().size());
    }

    private static ThydeLanguageServer newServer() {
        ThydeLanguageServer server = new ThydeLanguageServer();
        org.thyde.lsp.ThydeLanguageClient client = (org.thyde.lsp.ThydeLanguageClient) java.lang.reflect.Proxy.newProxyInstance(
            org.thyde.lsp.ThydeLanguageClient.class.getClassLoader(),
            new Class<?>[]{org.thyde.lsp.ThydeLanguageClient.class},
            (proxy, method, args) -> null);
        server.connect(client);
        return server;
    }

    private static ThydeLanguageServer createServer() throws Exception {
        ThydeLanguageServer server = newServer();
        InitializeParams params = new InitializeParams();
        params.setInitializationOptions(Map.of("autoExecuteTests", false));
        server.initialize(params).get(5, TimeUnit.SECONDS);
        return server;
    }

    private static List<DocumentSymbol> documentSymbols(ThydeLanguageServer server, String uri) throws Exception {
        var symbolsResult = server.documentSymbol(
            new DocumentSymbolParams(new TextDocumentIdentifier(uri))).get(5, TimeUnit.SECONDS);
        return symbolsResult.stream()
            .map(org.eclipse.lsp4j.jsonrpc.messages.Either::getRight)
            .collect(Collectors.toList());
    }

    private static DocumentSymbol find(List<DocumentSymbol> symbols, String name) {
        if (symbols == null) {
            return null;
        }
        return symbols.stream().filter(s -> name.equals(s.getName())).findFirst().orElse(null);
    }

    private static List<String> names(List<DocumentSymbol> symbols) {
        return symbols.stream().map(DocumentSymbol::getName).collect(Collectors.toList());
    }
}
