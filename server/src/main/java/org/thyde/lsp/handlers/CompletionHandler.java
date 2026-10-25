package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.services.LanguageClient;
import org.thyde.lsp.MockTyrParser;

import java.util.List;
import java.util.concurrent.CompletableFuture;

public class CompletionHandler {
    private LanguageClient client;

    public void setClient(LanguageClient client) {
        this.client = client;
    }

    public CompletableFuture<Either<List<CompletionItem>, CompletionList>> handleCompletion(CompletionParams params) {
        String uri = params.getTextDocument().getUri();
        Position position = params.getPosition();
        String text = MockTyrParser.getDocumentContent(uri);

        List<String> suggestions = MockTyrParser.getCompletionSuggestions(
            text,
            position.getLine(),
            position.getCharacter()
        );

        List<CompletionItem> items = suggestions.stream()
            .map(word -> {
                CompletionItem item = new CompletionItem(word);
                item.setKind(getKind(word));
                item.setDetail(getDetail(word));
                return item;
            })
            .toList();

        // Wrap in Either.left for lsp4j 1.0.0
        return CompletableFuture.completedFuture(Either.forLeft(items));
    }

    private CompletionItemKind getKind(String word) {
        return switch (word) {
            case "let", "fun", "if", "then", "else", "match", "with", "type", "data" ->
                CompletionItemKind.Keyword;
            default -> CompletionItemKind.Variable;
        };
    }

    private String getDetail(String word) {
        return MockTyrParser.getHoverInfo(word);
    }
}
