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
        // Resolve the default executable through the user's shell (see below)
        tyrExecutable = resolveExecutable(tyrExecutable);
    }

    public static void setTyrExecutable(String path) {
        tyrExecutable = resolveExecutable(path);
    }

    /**
     * Resolve a bare executable name (no '/') to an absolute path by asking the
     * user's login/interactive shell. The language server is typically started
     * by VS Code with an environment that does not contain the PATH
     * customizations from shell rc files (~/.bashrc etc.), so a bare name like
     * 'tyr' would not be resolvable there even though it works in the user's
     * bash. Absolute paths and names containing a directory are used as-is.
     * Falls back to the original name if resolution fails.
     */
    private static String resolveExecutable(String path) {
        if (path == null || path.isEmpty() || path.contains("/")) {
            return path;
        }
        String resolved = resolveViaShell(path);
        if (resolved != null) {
            System.err.println("[INFO] Resolved tyr executable '" + path + "' to " + resolved);
            return resolved;
        }
        return path;
    }

    private static String resolveViaShell(String executable) {
        try {
            Process process = new ProcessBuilder(
                "bash", "-l", "-i", "-c", "command -v \"$1\"", "_", executable)
                .start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            process.waitFor();
            // discard stderr (interactive bash may print job control warnings)
            process.getErrorStream().close();
            if (output.isEmpty()) {
                return null;
            }
            // take the first line in case of unexpected extra output
            return output.split("\\R")[0].trim();
        } catch (Exception e) {
            System.err.println("[WARN] Could not resolve '" + executable + "' via shell: " + e.getMessage());
            return null;
        }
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

    /** Result of a project compilation. */
    public static class CompileResult {
        public final int exitCode;
        public final String output;

        public CompileResult(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output;
        }
    }

    /**
     * Compiles a project and writes the annotated AST, so the AAST and the
     * lowering are up to date. Used to check compilation and to refresh the
     * AAST before tests are executed with --reuse-tl.
     * --keep-tmp-files is required so the lowering (out.tl) stays in the
     * project; otherwise tyr deletes it and --reuse-tl would recompile
     * from scratch on every test run.
     */
    public static CompileResult buildProject(String projectRoot) {
        try {
            Process process = createProcessBuilder(
                List.of(tyrExecutable, "build", "--AAST", "--keep-tmp-files", "-P=" + projectRoot))
                .redirectErrorStream(true).start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int exitCode = process.waitFor();
            return new CompileResult(exitCode, output);
        } catch (Exception e) {
            System.err.println("[ERROR] Error building project " + projectRoot + ": " + e.getMessage());
            return new CompileResult(-1, e.getMessage());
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
