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

        System.err.println("ThyDE Language Server v0.1.24 started from " + jarPath());
        if (!TyrCompilerProxy.isTyrAvailable()) {
            System.err.println("[WARN] Tyr compiler ('tyr') not found. Error detection disabled.");
        }

        Future<?> future = launcher.startListening();
        future.get(); // Blockiert, bis Server beendet wird
    }

    /**
     * Absolute path of the JAR this server was started from, so the log shows
     * unambiguously which build is running.
     */
    private static String jarPath() {
        try {
            return new java.io.File(Server.class.getProtectionDomain().getCodeSource()
                .getLocation().toURI()).getAbsolutePath();
        } catch (Exception e) {
            return "unknown location";
        }
    }
}
