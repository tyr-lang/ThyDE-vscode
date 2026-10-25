package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.thyde.lsp.MockTyrParser;

import java.util.List;
import java.util.concurrent.CompletableFuture;

public class DefinitionHandler {
    public CompletableFuture<Either<List<? extends Location>, List<? extends LocationLink>>> handleDefinition(TextDocumentPositionParams params) {
        String uri = params.getTextDocument().getUri();
        Position position = params.getPosition();
        String text = MockTyrParser.getDocumentContent(uri);

        String word = extractWordAtPosition(text, position);
        if (word == null) return CompletableFuture.completedFuture(Either.forLeft(List.of()));

        String[] lines = text.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.contains("let " + word + " =") || line.contains("fun " + word)) {
                int charPos = line.indexOf(word);
                Location location = new Location(
                    uri,
                    new Range(
                        new Position(i, charPos),
                        new Position(i, charPos + word.length())
                    )
                );
                return CompletableFuture.completedFuture(Either.forLeft(List.of(location)));
            }
        }
        return CompletableFuture.completedFuture(Either.forLeft(List.of()));
    }

    private String extractWordAtPosition(String text, Position position) {
        String[] lines = text.split("\n");
        if (position.getLine() >= lines.length) return null;
        String line = lines[position.getLine()];
        int charPos = position.getCharacter();

        int start = charPos;
        while (start > 0 && isWordChar(line.charAt(start - 1))) start--;

        int end = charPos;
        while (end < line.length() && isWordChar(line.charAt(end))) end++;

        return line.substring(start, end);
    }

    private boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}
