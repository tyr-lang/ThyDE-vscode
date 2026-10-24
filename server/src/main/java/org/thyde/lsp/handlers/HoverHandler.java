package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.*;
import org.thyde.lsp.MockTyrParser;

import java.util.concurrent.CompletableFuture;

public class HoverHandler {
    public CompletableFuture<Hover> handleHover(TextDocumentPositionParams params) {
        String uri = params.getTextDocument().getUri();
        Position position = params.getPosition();
        String text = MockTyrParser.getDocumentContent(uri);

        String word = extractWordAtPosition(text, position);
        if (word == null) return CompletableFuture.completedFuture(null);

        String info = MockTyrParser.getHoverInfo(word);
        if (info == null) return CompletableFuture.completedFuture(null);

        Hover hover = new Hover();
        MarkupContent content = new MarkupContent();
        content.setKind("markdown");
        content.setValue("```tyr\n" + info + "\n```");
        hover.setContents(content);
        return CompletableFuture.completedFuture(hover);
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
