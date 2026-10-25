package org.thyde.lsp;

import org.eclipse.lsp4j.jsonrpc.Launcher;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.LanguageClient;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.Future;

public class Server {
    public static void main(String[] args) throws Exception {
        InputStream in = System.in;
        OutputStream out = System.out;

        ThydeLanguageServer server = new ThydeLanguageServer();
        Launcher<LanguageClient> launcher = LSPLauncher.createServerLauncher(server, in, out);
        LanguageClient client = launcher.getRemoteProxy();
        server.connect(client);

        System.err.println("ThyDE Language Server v0.1.0 gestartet.");
        if (!TyrCompilerProxy.isTyrAvailable()) {
            System.err.println("[WARN] Tyr-Compiler ('tyr') nicht gefunden. Fehlererkennung deaktiviert.");
        }

        Future<?> future = launcher.startListening();
        future.get(); // Blockiert, bis Server beendet wird
    }
}
