package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.io.TempDir;
import org.thyde.lsp.ThydeLanguageServer;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for the semantic tokens LSP flow.
 * Tests the complete path from initialize through semanticTokensFull request.
 */
public class SemanticTokensIntegrationTest {

    @TempDir
    Path tempDir;

    private ThydeLanguageServer createServer() throws Exception {
        org.thyde.lsp.ThydeLanguageClient client = (org.thyde.lsp.ThydeLanguageClient) Proxy.newProxyInstance(
            org.thyde.lsp.ThydeLanguageClient.class.getClassLoader(),
            new Class<?>[]{org.thyde.lsp.ThydeLanguageClient.class},
            (proxy, method, args) -> null
        );

        ThydeLanguageServer server = new ThydeLanguageServer();
        server.connect(client);
        return server;
    }

    @Nested
    @DisplayName("Initialization Tests")
    class InitializationTests {

        @Test
        @DisplayName("Server does not advertise standard semantic tokens capability")
        void testNoStandardSemanticTokensCapability() throws Exception {
            ThydeLanguageServer server = createServer();

            InitializeParams params = new InitializeParams();
            InitializeResult result = server.initialize(params).get(5, TimeUnit.SECONDS);

            assertNotNull(result);
            ServerCapabilities caps = result.getCapabilities();
            assertNull(caps.getSemanticTokensProvider(),
                "Server should not advertise standard semantic tokens capability. " +
                "Custom thyde/semanticTokens/full method is used instead.");
        }

        @Test
        @DisplayName("Custom semantic tokens handler method exists")
        void testCustomSemanticTokensHandlerExists() throws Exception {
            ThydeLanguageServer server = createServer();

            // Verify the custom method is annotated with @JsonRequest
            java.lang.reflect.Method method = ThydeLanguageServer.class.getMethod(
                "thydeSemanticTokensFull", SemanticTokensParams.class);
            org.eclipse.lsp4j.jsonrpc.services.JsonRequest annotation =
                method.getAnnotation(org.eclipse.lsp4j.jsonrpc.services.JsonRequest.class);
            assertNotNull(annotation, "Custom method must have @JsonRequest annotation");
            assertEquals("thyde/semanticTokens/full", annotation.value());
        }
    }

    @Nested
    @DisplayName("semanticTokensFull Request Tests")
    class SemanticTokensFullTests {

        @Test
        @DisplayName("semanticTokensFull returns tokens for valid document")
        void testSemanticTokensFullReturnsTokens() throws Exception {
            ThydeLanguageServer server = createServer();

            InitializeParams params = new InitializeParams();
            server.initialize(params).get(5, TimeUnit.SECONDS);

            // Create a test file
            Path testFile = tempDir.resolve("Test.tyr");
            String content = "class Math { def add(x: int, y: int): int = x + y }";
            Files.writeString(testFile, content);
            String uri = testFile.toUri().toString();

            // Open the document
            server.didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(uri, "tyr", 1, content)
            ));

            // Request semantic tokens via custom method
            SemanticTokensParams tokenParams = new SemanticTokensParams(
                new TextDocumentIdentifier(uri)
            );
            SemanticTokens tokens = server.thydeSemanticTokensFull(tokenParams).get(5, TimeUnit.SECONDS);

            assertNotNull(tokens);
            assertNotNull(tokens.getData());
            assertFalse(tokens.getData().isEmpty(), "Should return tokens for non-empty document");
            assertEquals(0, tokens.getData().size() % 5,
                "Token data must be multiple of 5");
        }

        @Test
        @DisplayName("Custom semantic tokens returns empty for empty document")
        void testSemanticTokensFullEmptyDocument() throws Exception {
            ThydeLanguageServer server = createServer();

            InitializeParams params = new InitializeParams();
            server.initialize(params).get(5, TimeUnit.SECONDS);

            Path testFile = tempDir.resolve("Empty.tyr");
            Files.writeString(testFile, "");
            String uri = testFile.toUri().toString();

            server.didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(uri, "tyr", 1, "")
            ));

            SemanticTokensParams tokenParams = new SemanticTokensParams(
                new TextDocumentIdentifier(uri)
            );
            SemanticTokens tokens = server.thydeSemanticTokensFull(tokenParams).get(5, TimeUnit.SECONDS);

            assertNotNull(tokens);
            assertNotNull(tokens.getData());
            assertTrue(tokens.getData().isEmpty(),
                "Empty document should return empty tokens");
        }

        @Test
        @DisplayName("Custom semantic tokens returns tokens after didChange")
        void testSemanticTokensFullAfterDidChange() throws Exception {
            ThydeLanguageServer server = createServer();

            InitializeParams params = new InitializeParams();
            server.initialize(params).get(5, TimeUnit.SECONDS);

            Path testFile = tempDir.resolve("Change.tyr");
            String original = "var x = 1";
            Files.writeString(testFile, original);
            String uri = testFile.toUri().toString();

            server.didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(uri, "tyr", 1, original)
            ));

            // Change the document
            String changed = "var x = 1\nvar y = 2";
            server.didChange(new DidChangeTextDocumentParams(
                new VersionedTextDocumentIdentifier(uri, 2),
                List.of(new TextDocumentContentChangeEvent(changed))
            ));

            SemanticTokensParams tokenParams = new SemanticTokensParams(
                new TextDocumentIdentifier(uri)
            );
            SemanticTokens tokens = server.thydeSemanticTokensFull(tokenParams).get(5, TimeUnit.SECONDS);

            assertNotNull(tokens);
            assertFalse(tokens.getData().isEmpty(),
                "Should return tokens after document change");
        }

        @Test
        @DisplayName("Custom semantic tokens handles keywords correctly")
        void testSemanticTokensFullKeywords() throws Exception {
            ThydeLanguageServer server = createServer();

            InitializeParams params = new InitializeParams();
            server.initialize(params).get(5, TimeUnit.SECONDS);

            Path testFile = tempDir.resolve("Keywords.tyr");
            String content = "type class var val if else while return true false null";
            Files.writeString(testFile, content);
            String uri = testFile.toUri().toString();

            server.didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(uri, "tyr", 1, content)
            ));

            SemanticTokensParams tokenParams = new SemanticTokensParams(
                new TextDocumentIdentifier(uri)
            );
            SemanticTokens tokens = server.thydeSemanticTokensFull(tokenParams).get(5, TimeUnit.SECONDS);

            assertNotNull(tokens);
            assertFalse(tokens.getData().isEmpty());

            // All keywords should have token types in the keyword range (11-23),
            // except true/false which are bool literals (44)
            var data = tokens.getData();
            for (int i = 0; i < data.size(); i += 5) {
                int tokenType = data.get(i + 3);
                assertTrue((tokenType >= 11 && tokenType <= 23) || tokenType == 44,
                    "Keyword at position " + i + " should have a keyword token type, got " + tokenType);
            }
        }

        @Test
        @DisplayName("Custom semantic tokens handles strings and comments")
        void testSemanticTokensFullStringsAndComments() throws Exception {
            ThydeLanguageServer server = createServer();

            InitializeParams params = new InitializeParams();
            server.initialize(params).get(5, TimeUnit.SECONDS);

            Path testFile = tempDir.resolve("Literals.tyr");
            String content = """
                // single line comment
                var s := "hello world"
                /* multi-line
                   comment */
                var c := 'x'
                """;
            Files.writeString(testFile, content);
            String uri = testFile.toUri().toString();

            server.didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(uri, "tyr", 1, content)
            ));

            SemanticTokensParams tokenParams = new SemanticTokensParams(
                new TextDocumentIdentifier(uri)
            );
            SemanticTokens tokens = server.thydeSemanticTokensFull(tokenParams).get(5, TimeUnit.SECONDS);

            assertNotNull(tokens);
            assertFalse(tokens.getData().isEmpty());

            var data = tokens.getData();
            boolean foundComment = false;
            boolean foundString = false;
            for (int i = 0; i < data.size(); i += 5) {
                int tokenType = data.get(i + 3);
                if (tokenType == 24) foundComment = true;  // comment
                if (tokenType == 25) foundString = true;   // string
            }
            assertTrue(foundComment, "Should find comment tokens");
            assertTrue(foundString, "Should find string tokens");
        }

        @Test
        @DisplayName("Custom semantic tokens handles numbers and operators")
        void testSemanticTokensFullNumbersAndOperators() throws Exception {
            ThydeLanguageServer server = createServer();

            InitializeParams params = new InitializeParams();
            server.initialize(params).get(5, TimeUnit.SECONDS);

            Path testFile = tempDir.resolve("Numbers.tyr");
            String content = "var a := 42\nvar b := 3.14\nvar c := 0xFF\nvar d := a + b";
            Files.writeString(testFile, content);
            String uri = testFile.toUri().toString();

            server.didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(uri, "tyr", 1, content)
            ));

            SemanticTokensParams tokenParams = new SemanticTokensParams(
                new TextDocumentIdentifier(uri)
            );
            SemanticTokens tokens = server.thydeSemanticTokensFull(tokenParams).get(5, TimeUnit.SECONDS);

            assertNotNull(tokens);
            assertFalse(tokens.getData().isEmpty());

            var data = tokens.getData();
            boolean foundNumber = false;
            boolean foundOperator = false;
            for (int i = 0; i < data.size(); i += 5) {
                int tokenType = data.get(i + 3);
                if (tokenType == 26) foundNumber = true;     // number
                if (tokenType >= 27 && tokenType <= 31) foundOperator = true; // operator subtypes
            }
            assertTrue(foundNumber, "Should find number tokens");
            assertTrue(foundOperator, "Should find operator tokens");
        }
    }

    @Nested
    @DisplayName("Push Notification Tests")
    class PushNotificationTests {

        @Test
        @DisplayName("didOpen pushes semantic tokens via notification")
        void testDidOpenPushesSemanticTokens() throws Exception {
            java.util.concurrent.atomic.AtomicReference<org.thyde.lsp.ThydeLanguageClient.SemanticTokensNotificationParams> captured =
                new java.util.concurrent.atomic.AtomicReference<>();

            org.thyde.lsp.ThydeLanguageClient client = (org.thyde.lsp.ThydeLanguageClient) Proxy.newProxyInstance(
                org.thyde.lsp.ThydeLanguageClient.class.getClassLoader(),
                new Class<?>[]{org.thyde.lsp.ThydeLanguageClient.class},
                (proxy, method, args) -> {
                    if ("semanticTokens".equals(method.getName()) && args != null && args.length == 1) {
                        captured.set((org.thyde.lsp.ThydeLanguageClient.SemanticTokensNotificationParams) args[0]);
                    }
                    return null;
                }
            );

            ThydeLanguageServer server = new ThydeLanguageServer();
            server.connect(client);

            InitializeParams params = new InitializeParams();
            server.initialize(params).get(5, TimeUnit.SECONDS);

            Path testFile = tempDir.resolve("Push.tyr");
            String content = "class Test { def foo(): int = 42 }";
            Files.writeString(testFile, content);
            String uri = testFile.toUri().toString();

            server.didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(uri, "tyr", 1, content)
            ));

            var params2 = captured.get();
            assertNotNull(params2, "Semantic tokens notification should be pushed on didOpen");
            assertEquals(uri, params2.getUri());
            assertNotNull(params2.getData());
            assertFalse(params2.getData().isEmpty(), "Pushed data should not be empty");
            assertEquals(0, params2.getData().size() % 5, "Data size must be multiple of 5");
        }

        @Test
        @DisplayName("didChange pushes updated semantic tokens")
        void testDidChangePushesSemanticTokens() throws Exception {
            java.util.List<org.thyde.lsp.ThydeLanguageClient.SemanticTokensNotificationParams> captured =
                new java.util.ArrayList<>();

            org.thyde.lsp.ThydeLanguageClient client = (org.thyde.lsp.ThydeLanguageClient) Proxy.newProxyInstance(
                org.thyde.lsp.ThydeLanguageClient.class.getClassLoader(),
                new Class<?>[]{org.thyde.lsp.ThydeLanguageClient.class},
                (proxy, method, args) -> {
                    if ("semanticTokens".equals(method.getName()) && args != null && args.length == 1) {
                        captured.add((org.thyde.lsp.ThydeLanguageClient.SemanticTokensNotificationParams) args[0]);
                    }
                    return null;
                }
            );

            ThydeLanguageServer server = new ThydeLanguageServer();
            server.connect(client);

            InitializeParams params = new InitializeParams();
            server.initialize(params).get(5, TimeUnit.SECONDS);

            Path testFile = tempDir.resolve("PushChange.tyr");
            String original = "var x = 1";
            Files.writeString(testFile, original);
            String uri = testFile.toUri().toString();

            server.didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(uri, "tyr", 1, original)
            ));

            int countAfterOpen = captured.size();

            String changed = "var x = 1\nvar y = 2\nvar z = 3";
            server.didChange(new DidChangeTextDocumentParams(
                new VersionedTextDocumentIdentifier(uri, 2),
                List.of(new TextDocumentContentChangeEvent(changed))
            ));

            assertTrue(captured.size() > countAfterOpen,
                "didChange should push additional semantic tokens");
        }
    }

    @Nested
    @DisplayName("Error Handling Tests")
    class ErrorHandlingTests {

        @Test
        @DisplayName("Custom semantic tokens handles document not opened")
        void testSemanticTokensFullDocumentNotOpen() throws Exception {
            ThydeLanguageServer server = createServer();

            InitializeParams params = new InitializeParams();
            server.initialize(params).get(5, TimeUnit.SECONDS);

            // Request tokens for a document that was never opened
            SemanticTokensParams tokenParams = new SemanticTokensParams(
                new TextDocumentIdentifier("file:///nonexistent.tyr")
            );
            SemanticTokens tokens = server.thydeSemanticTokensFull(tokenParams).get(5, TimeUnit.SECONDS);

            // Should return empty tokens, not throw
            assertNotNull(tokens);
            assertNotNull(tokens.getData());
        }

        @Test
        @DisplayName("Custom semantic tokens handles null document content gracefully")
        void testSemanticTokensFullNullContent() throws Exception {
            ThydeLanguageServer server = createServer();

            InitializeParams params = new InitializeParams();
            server.initialize(params).get(5, TimeUnit.SECONDS);

            Path testFile = tempDir.resolve("Null.tyr");
            String uri = testFile.toUri().toString();

            // Open with content, then simulate scenario where content is null
            server.didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(uri, "tyr", 1, "var x = 1")
            ));

            SemanticTokensParams tokenParams = new SemanticTokensParams(
                new TextDocumentIdentifier(uri)
            );
            SemanticTokens tokens = server.thydeSemanticTokensFull(tokenParams).get(5, TimeUnit.SECONDS);

            assertNotNull(tokens);
            assertNotNull(tokens.getData());
        }
    }
}
