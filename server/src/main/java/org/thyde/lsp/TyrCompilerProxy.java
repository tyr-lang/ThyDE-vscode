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
            System.err.println("[ERROR] Could not create temp directory: " + e.getMessage());
        }
    }

    public static void setTyrExecutable(String path) {
        tyrExecutable = path;
    }

    public static String getTyrExecutable() {
        return tyrExecutable;
    }

    /**
     * Creates a process builder without editor-bundled native libraries.
     * VS Code extensions can inject an LD_LIBRARY_PATH that is incompatible
     * with the system libraries required by tyr and sleipnir.
     */
    public static ProcessBuilder createProcessBuilder(List<String> command) {
        ProcessBuilder processBuilder = new ProcessBuilder(command);
        String libraryPath = processBuilder.environment().get("LD_LIBRARY_PATH");
        if (libraryPath != null) {
            List<String> filteredPaths = new ArrayList<>();
            for (String path : libraryPath.split(File.pathSeparator)) {
                if (!path.contains("/.vscode/extensions/")
                    && !path.contains("/.vscode-server/extensions/")
                    && !path.contains("/.vscode-insiders/extensions/")) {
                    filteredPaths.add(path);
                }
            }
            if (filteredPaths.isEmpty()) {
                processBuilder.environment().remove("LD_LIBRARY_PATH");
            } else {
                processBuilder.environment().put("LD_LIBRARY_PATH", String.join(File.pathSeparator, filteredPaths));
            }
        }
        return processBuilder;
    }

    public static boolean isTyrAvailable() {
        try {
            Process process = createProcessBuilder(List.of(tyrExecutable))
                .redirectErrorStream(true)
                .start();
            int exitCode = process.waitFor();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static String checkSyntax(String uri, String content) {
        if (!isTyrAvailable()) {
            return null;
        }

        try {
            Path tempFile = createTempFile(uri, content);
            Process process = createProcessBuilder(
                List.of(tyrExecutable, "test", tempFile.toString())
            ).redirectErrorStream(true).start();

            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int exitCode = process.waitFor();

            if (exitCode != 0) {
                return output;
            }
            return null;
        } catch (Exception e) {
            System.err.println("[ERROR] Error calling Tyr compiler: " + e.getMessage());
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
                System.err.println("[WARN] Could not delete temp file: " + file);
            }
        });
        tempFiles.clear();
    }
}
