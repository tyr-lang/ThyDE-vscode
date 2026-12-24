package org.thyde.lsp;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.jsonrpc.services.JsonNotification;
import org.eclipse.lsp4j.services.*;
import org.thyde.lsp.handlers.*;

import java.util.List;
import java.util.concurrent.CompletableFuture;

public class ThydeLanguageServer implements LanguageServer, TextDocumentService {
    private LanguageClient client;
    private final CompletionHandler completionHandler = new CompletionHandler();
    private final DiagnosticHandler diagnosticHandler = new DiagnosticHandler();
    private final HoverHandler hoverHandler = new HoverHandler();
    private final DefinitionHandler definitionHandler = new DefinitionHandler();
    private final TestHandler testHandler = new TestHandler();

    public void connect(LanguageClient client) {
        this.client = client;
        this.diagnosticHandler.setClient(client);
        this.completionHandler.setClient(client);
        this.testHandler.setClient(client);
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
        }

        ServerCapabilities capabilities = new ServerCapabilities();
        capabilities.setTextDocumentSync(TextDocumentSyncKind.Incremental);
        capabilities.setCompletionProvider(new CompletionOptions(true, List.of(".", " ")));
        capabilities.setHoverProvider(true);
        capabilities.setDefinitionProvider(true);
        capabilities.setCodeLensProvider(new CodeLensOptions(false));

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
        
        diagnosticHandler.didOpen(params);
        testHandler.cacheDocument(uri, text);
        
        if (testHandler.isAutoExecute() && text.contains("test ")) {
            testHandler.runTestsForDocument(uri, text, getProjectRoot(uri));
        }
    }

    @Override
    public void didChange(DidChangeTextDocumentParams params) {
        String uri = params.getTextDocument().getUri();
        diagnosticHandler.didChange(params);
        
        String text = diagnosticHandler.getDocumentContent(uri);
        if (text != null) {
            testHandler.cacheDocument(uri, text);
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
        String text = diagnosticHandler.getDocumentContent(uri);
        
        diagnosticHandler.didSave(params);
        
        if (testHandler.isAutoExecute() && text != null && text.contains("test ")) {
            testHandler.runTestsForDocument(uri, text, getProjectRoot(uri));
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
            System.err.println("[ERROR] Fehler beim Suchen des Projektverzeichnisses: " + e.getMessage());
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
    public CompletableFuture<List<? extends CodeLens>> codeLens(CodeLensParams params) {
        String uri = params.getTextDocument().getUri();
        return CompletableFuture.completedFuture(testHandler.getCodeLenses(uri));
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
        String text = diagnosticHandler.getDocumentContent(uri);
        if (text != null) {
            testHandler.runTestsForDocument(uri, text, getProjectRoot(uri));
        }
    }
}
