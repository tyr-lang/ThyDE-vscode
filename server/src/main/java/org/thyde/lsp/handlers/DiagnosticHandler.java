package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.services.LanguageClient;
import org.thyde.lsp.MockTyrParser;
import org.thyde.lsp.TyrCompilerProxy;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.regex.*;

public class DiagnosticHandler {
    private LanguageClient client;
    private final Map<String, String> documentCache = new HashMap<>();
    private static final Pattern ERROR_PATTERN = Pattern.compile(
        "error:\\s*(?<message>.+?)\\s*at\\s*line\\s*(?<line>\\d+),\\s*column\\s*(?<column>\\d+)"
    );

    public void setClient(LanguageClient client) {
        this.client = client;
    }

    public void didOpen(DidOpenTextDocumentParams params) {
        String uri = params.getTextDocument().getUri();
        String text = params.getTextDocument().getText();
        documentCache.put(uri, text);
        MockTyrParser.cacheDocument(uri, text);
        publishDiagnostics(uri);
    }

    public void didChange(DidChangeTextDocumentParams params) {
        String uri = params.getTextDocument().getUri();
        String text = applyChanges(params);
        documentCache.put(uri, text);
        MockTyrParser.cacheDocument(uri, text);
        publishDiagnostics(uri);
    }

    public void didClose(DidCloseTextDocumentParams params) {
        String uri = params.getTextDocument().getUri();
        documentCache.remove(uri);
        client.publishDiagnostics(new PublishDiagnosticsParams(uri, List.of()));
    }

    public void didSave(DidSaveTextDocumentParams params) {
        publishDiagnostics(params.getTextDocument().getUri());
    }

    private void publishDiagnostics(String uri) {
        String text = documentCache.get(uri);
        if (text == null) return;

        List<Diagnostic> diagnostics = new ArrayList<>();

        // 1. Syntaxprufung via Tyr-Compiler
        if (TyrCompilerProxy.isTyrAvailable()) {
            String errorOutput = TyrCompilerProxy.checkSyntax(uri, text);
            if (errorOutput != null) {
                diagnostics.addAll(parseCompilerErrors(errorOutput));
            }
        }

        // 2. Fallback: Einfache Syntaxprufung (falls Compiler nicht verfgbar)
        if (diagnostics.isEmpty()) {
            diagnostics.addAll(simpleSyntaxCheck(text));
        }

        client.publishDiagnostics(new PublishDiagnosticsParams(uri, diagnostics));
    }

    private List<Diagnostic> parseCompilerErrors(String errorOutput) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        Matcher matcher = ERROR_PATTERN.matcher(errorOutput);

        while (matcher.find()) {
            String message = matcher.group("message");
            int line = Integer.parseInt(matcher.group("line")) - 1; // 0-based
            int column = Integer.parseInt(matcher.group("column")) - 1;

            Diagnostic diagnostic = new Diagnostic();
            diagnostic.setRange(new Range(
                new Position(line, column),
                new Position(line, column + 1) // 1 Zeichen lang
            ));
            diagnostic.setMessage(message);
            diagnostic.setSeverity(DiagnosticSeverity.Error);
            diagnostic.setSource("Tyr Compiler");
            diagnostics.add(diagnostic);
        }
        return diagnostics;
    }

    private List<Diagnostic> simpleSyntaxCheck(String text) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        String[] lines = text.split("\n");

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            // Beispiel: Prufung auf fehlende Semikolons nach let/fun
            if ((line.startsWith("let ") || line.startsWith("fun ")) && !line.endsWith(";")) {
                int endPos = line.length();
                Diagnostic diagnostic = new Diagnostic();
                diagnostic.setRange(new Range(
                    new Position(i, endPos),
                    new Position(i, endPos + 1)
                ));
                diagnostic.setMessage("Fehlendes Semikolon");
                diagnostic.setSeverity(DiagnosticSeverity.Warning);
                diagnostic.setSource("ThyDE");
                diagnostics.add(diagnostic);
            }
        }
        return diagnostics;
    }

    private String applyChanges(DidChangeTextDocumentParams params) {
        String uri = params.getTextDocument().getUri();
        String oldText = documentCache.get(uri);
        for (TextDocumentContentChangeEvent change : params.getContentChanges()) {
            if (change.getRange() != null) {
                int startOffset = offsetAt(oldText, change.getRange().getStart());
                int endOffset = offsetAt(oldText, change.getRange().getEnd());
                oldText = oldText.substring(0, startOffset) + change.getText() + oldText.substring(endOffset);
            } else {
                oldText = change.getText();
            }
        }
        return oldText;
    }

    private int offsetAt(String text, Position position) {
        int offset = 0;
        for (int i = 0; i < position.getLine(); i++) {
            offset = text.indexOf('\n', offset) + 1;
        }
        return offset + position.getCharacter();
    }
}
