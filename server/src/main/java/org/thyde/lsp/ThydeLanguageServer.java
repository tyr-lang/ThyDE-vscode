package org.thyde.lsp;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.jsonrpc.services.JsonNotification;
import org.eclipse.lsp4j.jsonrpc.services.JsonRequest;
import org.eclipse.lsp4j.services.*;
import org.thyde.lsp.TyrCompilerProxy;
import org.thyde.lsp.handlers.*;

import java.util.List;
import java.util.concurrent.CompletableFuture;

public class ThydeLanguageServer implements LanguageServer, TextDocumentService {
    private ThydeLanguageClient client;
    private final CompletionHandler completionHandler = new CompletionHandler();
    private final DiagnosticHandler diagnosticHandler = new DiagnosticHandler();
    private final HoverHandler hoverHandler = new HoverHandler();
    private final DefinitionHandler definitionHandler = new DefinitionHandler();
    private final TestHandler testHandler = new TestHandler();
    private final SemanticTokensHandler semanticTokensHandler = new SemanticTokensHandler();
    private final DocumentSymbolHandler documentSymbolHandler = new DocumentSymbolHandler();

    public void connect(ThydeLanguageClient client) {
        this.client = client;
        this.diagnosticHandler.setClient(client);
        this.diagnosticHandler.setOnCompileSuccess(uri -> {
            testHandler.markTests(uri, SemanticTokensHandler.T_TEST_COMPILED);
            String text = diagnosticHandler.getDocumentContent(uri);
            if (text != null) {
                pushSemanticTokens(uri, text);
            }
        });
        this.completionHandler.setClient(client);
        this.testHandler.setClient(client);
        this.testHandler.setOnTestsCompleted(uri -> {
            String text = diagnosticHandler.getDocumentContent(uri);
            if (text != null) {
                pushSemanticTokens(uri, text);
            }
        });
    }

    @Override
    public CompletableFuture<InitializeResult> initialize(InitializeParams params) {
        // Read autoExecute from initialization options
        Object initOptions = params.getInitializationOptions();
        if (initOptions instanceof java.util.Map) {
            java.util.Map<?, ?> options = (java.util.Map<?, ?>) initOptions;
            Object autoExecute = options.get("autoExecuteTests");
            if (autoExecute instanceof Boolean) {
                testHandler.setAutoExecute((Boolean) autoExecute);
            }
            Object compilerPath = options.get("compilerPath");
            if (compilerPath instanceof String && !((String) compilerPath).isEmpty()) {
                TyrCompilerProxy.setTyrExecutable((String) compilerPath);
                System.err.println("[INFO] Tyr executable set to: " + TyrCompilerProxy.getTyrExecutable());
            }
        }
        System.err.println("[DEBUG] autoExecuteTests=" + testHandler.isAutoExecute());

        ServerCapabilities capabilities = new ServerCapabilities();
        capabilities.setTextDocumentSync(TextDocumentSyncKind.Incremental);
        capabilities.setCompletionProvider(new CompletionOptions(true, List.of(".", " ")));
        capabilities.setHoverProvider(true);
        capabilities.setDefinitionProvider(true);
        capabilities.setDocumentSymbolProvider(true);
        capabilities.setCodeLensProvider(new CodeLensOptions(false));
        // Semantic tokens handled via custom thyde/semanticTokens/full request
        // to avoid LSP4J 1.0.0 dispatching issues with standard LSP method.

        TextDocumentSyncOptions syncOptions = new TextDocumentSyncOptions();
        syncOptions.setOpenClose(true);
        syncOptions.setChange(TextDocumentSyncKind.Incremental);
        syncOptions.setSave(new SaveOptions(true));
        capabilities.setTextDocumentSync(syncOptions);

        return CompletableFuture.completedFuture(new InitializeResult(capabilities));
    }

    @Override
    public CompletableFuture<Object> shutdown() {
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public void exit() {
        System.exit(0);
    }

    @Override
    public TextDocumentService getTextDocumentService() {
        return this;
    }

    @Override
    public WorkspaceService getWorkspaceService() {
        return null;
    }

    // --- TextDocumentService ---
    @Override
    public void didOpen(DidOpenTextDocumentParams params) {
        String uri = params.getTextDocument().getUri();
        String text = params.getTextDocument().getText();
        System.err.println("[DEBUG] didOpen: " + uri + ", autoExecute=" + testHandler.isAutoExecute()
            + ", hasTests=" + text.contains("test "));

        diagnosticHandler.didOpen(params);
        testHandler.cacheDocument(uri, text);

        pushSemanticTokens(uri, text);

        if (testHandler.isAutoExecute() && text.contains("test ")) {
            String projectRoot = getProjectRoot(uri);
            CompletableFuture.runAsync(() -> testHandler.runTestsForDocument(uri, text, projectRoot));
        }
    }

    @Override
    public void didChange(DidChangeTextDocumentParams params) {
        String uri = params.getTextDocument().getUri();
        System.err.println("[DEBUG] didChange: " + uri);
        diagnosticHandler.didChange(params);

        String text = diagnosticHandler.getDocumentContent(uri);
        if (text != null) {
            testHandler.cacheDocument(uri, text);
            // Changed tests are grey immediately until they compile again
            testHandler.markTests(uri, SemanticTokensHandler.T_TEST_PENDING);
            pushSemanticTokens(uri, text);
        }
    }

    /**
     * Compute semantic tokens and push them to the client via notification.
     */
    private void pushSemanticTokens(String uri, String text) {
        if (client == null || text == null) {
            return;
        }
        try {
            String projectRoot = getProjectRoot(uri);
            java.util.Map<String, Integer> testStatuses = testHandler.getTestStatuses(uri);
            SemanticTokens tokens = semanticTokensHandler.computeSemanticTokens(uri, projectRoot, text, testStatuses);
            if (tokens.getData() != null && !tokens.getData().isEmpty()) {
                ThydeLanguageClient.SemanticTokensNotificationParams params =
                    new ThydeLanguageClient.SemanticTokensNotificationParams(uri, tokens.getData());
                client.semanticTokens(params);
            }
        } catch (Exception e) {
            System.err.println("[ERROR] Failed to push semantic tokens for " + uri + ": " + e.getMessage());
        }
    }

    @Override
    public void didClose(DidCloseTextDocumentParams params) {
        String uri = params.getTextDocument().getUri();
        diagnosticHandler.didClose(params);
        testHandler.removeDocument(uri);
    }

    @Override
    public void didSave(DidSaveTextDocumentParams params) {
        String uri = params.getTextDocument().getUri();
        System.err.println("[DEBUG] didSave: " + uri);
        String text = diagnosticHandler.getDocumentContent(uri);
        
        diagnosticHandler.didSave(params);
        
        if (testHandler.isAutoExecute() && text != null && text.contains("test ")) {
            String projectRoot = getProjectRoot(uri);
            CompletableFuture.runAsync(() -> testHandler.runTestsForDocument(uri, text, projectRoot));
        }
    }
    
    // --- Test-Methoden ---
    private String getProjectRoot(String uri) {
        try {
            java.net.URI fileUri = new java.net.URI(uri);
            java.nio.file.Path filePath = java.nio.file.Paths.get(fileUri);
            java.nio.file.Path current = filePath;
            
            while (current != null && current.getNameCount() > 0) {
                java.nio.file.Path packageFile = current.resolve("package.draupnir");
                if (java.nio.file.Files.exists(packageFile)) {
                    return current.toString();
                }
                
                java.nio.file.Path srcDir = current.resolve("src");
                if (java.nio.file.Files.exists(srcDir) && java.nio.file.Files.isDirectory(srcDir)) {
                    return current.toString();
                }
                
                current = current.getParent();
            }
            
            return filePath.getParent().toString();
        } catch (Exception e) {
            System.err.println("[ERROR] Error finding project directory: " + e.getMessage());
            return ".";
        }
    }

    // --- Feature-Handler ---
    @Override
    public CompletableFuture<Either<List<CompletionItem>, CompletionList>> completion(CompletionParams params) {
        return completionHandler.handleCompletion(params);
    }

    @Override
    public CompletableFuture<Hover> hover(HoverParams params) {
        String uri = params.getTextDocument().getUri();
        Hover testHover = testHandler.hover(uri, params.getPosition());
        if (testHover != null) {
            return CompletableFuture.completedFuture(testHover);
        }
        return hoverHandler.handleHover(new TextDocumentPositionParams(
            params.getTextDocument(),
            params.getPosition()
        ));
    }

    @Override
    public CompletableFuture<Either<List<? extends Location>, List<? extends LocationLink>>> definition(DefinitionParams params) {
        return definitionHandler.handleDefinition(new TextDocumentPositionParams(
            params.getTextDocument(),
            params.getPosition()
        ));
    }

    @Override
    public CompletableFuture<List<Either<SymbolInformation, DocumentSymbol>>> documentSymbol(DocumentSymbolParams params) {
        String uri = params.getTextDocument().getUri();
        String projectRoot = getProjectRoot(uri);
        String documentText = diagnosticHandler.getDocumentContent(uri);
        System.err.println("[DEBUG] documentSymbol requested: " + uri + ", projectRoot: " + projectRoot
            + ", textLength: " + (documentText == null ? "null" : documentText.length()));
        List<DocumentSymbol> symbols = documentSymbolHandler.getDocumentSymbols(uri, projectRoot, documentText);
        System.err.println("[DEBUG] documentSymbol result: " + symbols.size() + " symbols for " + uri);
        return CompletableFuture.completedFuture(symbols.stream()
            .map(s -> Either.<SymbolInformation, DocumentSymbol>forRight(s))
            .collect(java.util.stream.Collectors.toList()));
    }

    @Override
    public CompletableFuture<List<? extends CodeLens>> codeLens(CodeLensParams params) {
        String uri = params.getTextDocument().getUri();
        System.err.println("[DEBUG] codeLens requested: " + uri);
        return CompletableFuture.completedFuture(testHandler.getCodeLenses(uri));
    }

    @Override
    public CompletableFuture<SemanticTokens> semanticTokensFull(SemanticTokensParams params) {
        return handleSemanticTokensFull(params);
    }

    /**
     * Custom request handler for semantic tokens.
     * Uses a custom method name to bypass LSP4J 1.0.0 dispatching issues
     * with the standard textDocument/semanticTokens/full method.
     */
    @JsonRequest("thyde/semanticTokens/full")
    public CompletableFuture<SemanticTokens> thydeSemanticTokensFull(SemanticTokensParams params) {
        return handleSemanticTokensFull(params);
    }

    private CompletableFuture<SemanticTokens> handleSemanticTokensFull(SemanticTokensParams params) {
        String uri = params.getTextDocument().getUri();
        String projectRoot = getProjectRoot(uri);
        String documentText = diagnosticHandler.getDocumentContent(uri);
        java.util.Map<String, Integer> testStatuses = testHandler.getTestStatuses(uri);
        SemanticTokens result = semanticTokensHandler.computeSemanticTokens(uri, projectRoot, documentText, testStatuses);
        return CompletableFuture.completedFuture(result);
    }

    /**
     * Params for the thyde/runTests custom notification.
     */
    public static class RunTestsParams {
        private String uri;

        public String getUri() {
            return uri;
        }

        public void setUri(String uri) {
            this.uri = uri;
        }
    }

    /**
     * Custom notification to trigger test re-run for a document.
     * Sent by the client when the user clicks a test CodeLens.
     */
    @JsonNotification("thyde/runTests")
    public void runTestsNotification(RunTestsParams params) {
        String uri = params.getUri();
        System.err.println("[INFO] Run tests notification received: " + uri);
        String text = diagnosticHandler.getDocumentContent(uri);
        if (text != null) {
            String projectRoot = getProjectRoot(uri);
            CompletableFuture.runAsync(() -> testHandler.runTestsForDocument(uri, text, projectRoot));
        }
    }
}
