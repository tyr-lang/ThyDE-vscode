package org.thyde.lsp;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Locates the Tyr project root of a source file.
 */
public class ProjectUtils {

    /**
     * Finds the project directory (the directory with package.draupnir or a
     * src directory) by walking up from the given file. Falls back to the
     * file's parent directory.
     */
    public static Path findProjectRoot(Path filePath) {
        Path current = filePath;

        while (current != null && current.getNameCount() > 0) {
            Path packageFile = current.resolve("package.draupnir");
            if (Files.exists(packageFile)) {
                return current;
            }

            Path srcDir = current.resolve("src");
            if (Files.exists(srcDir) && Files.isDirectory(srcDir)) {
                return current;
            }

            current = current.getParent();
        }

        return filePath.getParent();
    }
}
