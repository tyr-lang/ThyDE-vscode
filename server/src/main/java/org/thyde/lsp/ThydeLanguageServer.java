package org.thyde.lsp;

import org.eclipse.lsp4j.*;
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

    @Override
    public void connect(LanguageClient client) {
        this.client = client;
        this.diagnosticHandler.setClient(client);
        this.completionHandler.setClient(client);
    }

    @Override
    public CompletableFuture<InitializeResult> initialize(InitializeParams params) {
        ServerCapabilities capabilities = new ServerCapabilities();
        capabilities.setTextDocumentSync(TextDocumentSyncKind.Incremental);
        capabilities.setCompletionProvider(new CompletionOptions(true, List.of(".", " ")));
        capabilities.setHoverProvider(true);
        capabilities.setDefinitionProvider(true);

        // Inkrementelle Synchronisation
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

    // --- TextDocumentService ---
    @Override
    public void didOpen(DidOpenTextDocumentParams params) {
        diagnosticHandler.didOpen(params);
    }

    @Override
    public void didChange(DidChangeTextDocumentParams params) {
        diagnosticHandler.didChange(params);
    }

    @Override
    public void didClose(DidCloseTextDocumentParams params) {
        diagnosticHandler.didClose(params);
    }

    @Override
    public void didSave(DidSaveTextDocumentParams params) {
        diagnosticHandler.didSave(params);
    }

    // --- Feature-Handler ---
    @Override
    public CompletableFuture<List<CompletionItem>> completion(CompletionParams params) {
        return completionHandler.handleCompletion(params);
    }

    @Override
    public CompletableFuture<Hover> hover(TextDocumentPositionParams params) {
        return hoverHandler.handleHover(params);
    }

    @Override
    public CompletableFuture<List<? extends Location>> definition(TextDocumentPositionParams params) {
        return definitionHandler.handleDefinition(params);
    }
}
