package org.thyde.lsp;

import org.eclipse.lsp4j.jsonrpc.Launcher;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.Future;

public class Server {
    public static void main(String[] args) throws Exception {
        InputStream in = System.in;
        OutputStream out = System.out;

        ThydeLanguageServer server = new ThydeLanguageServer();
        Launcher<ThydeLanguageClient> launcher = new Launcher.Builder<ThydeLanguageClient>()
            .setLocalService(server)
            .setRemoteInterface(ThydeLanguageClient.class)
            .setInput(in)
            .setOutput(out)
            .create();
        ThydeLanguageClient client = launcher.getRemoteProxy();
        server.connect(client);

        System.err.println("ThyDE Language Server v0.1.23 started.");
        if (!TyrCompilerProxy.isTyrAvailable()) {
            System.err.println("[WARN] Tyr compiler ('tyr') not found. Error detection disabled.");
        }

        Future<?> future = launcher.startListening();
        future.get(); // Blockiert, bis Server beendet wird
    }
}
