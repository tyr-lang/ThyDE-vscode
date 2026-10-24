package org.thyde.lsp;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public class TyrCompilerProxy {
    private static final String DEFAULT_TYR_EXECUTABLE = "tyr";
    private static String tyrExecutable = DEFAULT_TYR_EXECUTABLE;
    private static final Map<String, Path> tempFiles = new ConcurrentHashMap<>();
    private static final Path tempDir = Paths.get(System.getProperty("java.io.tmpdir"), "thyde-lsp");

    static {
        try {
            Files.createDirectories(tempDir);
        } catch (IOException e) {
            System.err.println("[ERROR] Konnte Temp-Verzeichnis nicht erstellen: " + e.getMessage());
        }
    }

    public static void setTyrExecutable(String path) {
        tyrExecutable = path;
    }

    public static boolean isTyrAvailable() {
        try {
            // Teste, ob tyr verfgbar ist (ohne Argumente oder mit --help)
            Process process = new ProcessBuilder(tyrExecutable)
                .redirectErrorStream(true)
                .start();
            int exitCode = process.waitFor();
            // Tyr ohne Argumente sollte einen Fehler oder Help ausgeben, aber exit code != 0 ist ok
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static String checkSyntax(String uri, String content) {
        if (!isTyrAvailable()) {
            return null; // Keine Prfung m6glich
        }

        try {
            Path tempFile = createTempFile(uri, content);
            // Fhre 'tyr test' aus (wie vom User angegeben)
            Process process = new ProcessBuilder(
                tyrExecutable,
                "test",
                tempFile.toString()
            ).redirectErrorStream(true).start();

            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int exitCode = process.waitFor();

            if (exitCode != 0) {
                return output; // Fehlerausgabe
            }
            return null; // Kein Fehler
        } catch (Exception e) {
            System.err.println("[ERROR] Fehler beim Aufruf des Tyr-Compilers: " + e.getMessage());
            return null;
        }
    }

    private static Path createTempFile(String uri, String content) throws IOException {
        String safeUri = uri.replaceAll("[^a-zA-Z0-9._-]", "_");
        Path tempFile = tempDir.resolve(safeUri + ".tyr");
        Files.write(tempFile, content.getBytes(StandardCharsets.UTF_8));
        tempFiles.put(uri, tempFile);
        return tempFile;
    }

    public static void cleanupTempFiles() {
        tempFiles.values().forEach(file -> {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                System.err.println("[WARN] Konnte Temp-Datei nicht lschen: " + file);
            }
        });
        tempFiles.clear();
    }
}
