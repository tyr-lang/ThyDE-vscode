package org.thyde.lsp;

import org.eclipse.lsp4j.jsonrpc.services.JsonNotification;
import org.eclipse.lsp4j.services.LanguageClient;

import java.util.List;

/**
 * Extended language client interface with custom ThyDE notifications.
 */
public interface ThydeLanguageClient extends LanguageClient {

    /**
     * Parameters for the thyde/semanticTokens notification.
     */
    class SemanticTokensNotificationParams {
        private String uri;
        private List<Integer> data;

        public SemanticTokensNotificationParams() {
        }

        public SemanticTokensNotificationParams(String uri, List<Integer> data) {
            this.uri = uri;
            this.data = data;
        }

        public String getUri() {
            return uri;
        }

        public void setUri(String uri) {
            this.uri = uri;
        }

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    /**
     * Push semantic tokens to the client.
     * Data is LSP delta-encoded: [deltaLine, deltaStart, length, tokenType, modifiers, ...]
     */
    @JsonNotification("thyde/semanticTokens")
    void semanticTokens(SemanticTokensNotificationParams params);
}
