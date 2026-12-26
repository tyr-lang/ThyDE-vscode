package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.services.LanguageClient;
import org.thyde.lsp.CompilerErrorParser;
import org.thyde.lsp.MockTyrParser;
import org.thyde.lsp.ProjectUtils;
import org.thyde.lsp.TyrCompilerProxy;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.function.Consumer;

public class DiagnosticHandler {
    private LanguageClient client;
    private final Map<String, String> documentCache = new HashMap<>();
    private Consumer<String> onCompileSuccess;

    public void setClient(LanguageClient client) {
        this.client = client;
    }

    /** Called with the document URI whenever a project compilation succeeds. */
    public void setOnCompileSuccess(Consumer<String> onCompileSuccess) {
        this.onCompileSuccess = onCompileSuccess;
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
        boolean compiled = false;

        if (TyrCompilerProxy.isTyrAvailable()) {
            try {
                Path filePath = Paths.get(new java.net.URI(uri));
                Path projectRoot = ProjectUtils.findProjectRoot(filePath);
                String targetFileName = filePath.getFileName().toString();

                // Build with AAST: checks compilation and refreshes the AAST
                // and lowering that tests subsequently reuse with --reuse-tl.
                TyrCompilerProxy.CompileResult result =
                    TyrCompilerProxy.buildProject(projectRoot.toString());

                List<Diagnostic> allErrors = CompilerErrorParser.parse(result.output, null);
                boolean hasErrors = !allErrors.isEmpty() || result.output.contains("[error]");
                compiled = !hasErrors;

                diagnostics.addAll(CompilerErrorParser.parse(result.output, targetFileName));
            } catch (Exception e) {
                System.err.println("[ERROR] Error during compilation check for " + uri + ": " + e.getMessage());
            }
        }

        client.publishDiagnostics(new PublishDiagnosticsParams(uri, diagnostics));
        if (compiled && onCompileSuccess != null) {
            onCompileSuccess.accept(uri);
        }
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

    public String getDocumentContent(String uri) {
        return documentCache.get(uri);
    }
}
