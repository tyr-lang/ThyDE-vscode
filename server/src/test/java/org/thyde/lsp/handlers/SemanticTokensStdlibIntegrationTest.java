package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.SemanticTokens;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration test over a copy of the Tyr standard library in
 * {@code test-projects/stdlib}. Every package has been compiled with
 * {@code tyr build --AAST} (the stdlib compiles, so its AAST files are
 * checked in next to the sources), and this test ensures that every
 * non-whitespace character of every stdlib source file is covered by a
 * semantic token — i.e. real-world stdlib code gets fully colored.
 */
public class SemanticTokensStdlibIntegrationTest {

    private static final Path STDLIB = Path.of("../test-projects/stdlib").toAbsolutePath().normalize();

    @Test
    @DisplayName("Every non-whitespace character of every stdlib source file gets a semantic token")
    void stdlibSourcesAreFullyCovered() throws Exception {
        assertTrue(Files.isDirectory(STDLIB), "stdlib test project not found: " + STDLIB);

        SemanticTokensHandler handler = new SemanticTokensHandler();
        int fileCount = 0;
        int declarationTokens = 0;

        List<Path> packages;
        try (Stream<Path> stream = Files.list(STDLIB)) {
            packages = stream.filter(Files::isDirectory).sorted().toList();
        }

        for (Path pkg : packages) {
            List<Path> sources;
            try (Stream<Path> stream = Files.walk(pkg)) {
                sources = stream.filter(p -> p.toString().endsWith(".tyr")).sorted().toList();
            }
            if (sources.isEmpty()) {
                continue; // aggregate package without sources (e.g. 'all')
            }

            Path aast = pkg.resolve("out.aast.sg");
            assertTrue(Files.exists(aast),
                "Missing compiled AAST for stdlib package " + pkg.getFileName()
                    + " (regenerate with: tyr build --AAST -P=test-projects/stdlib/" + pkg.getFileName() + ")");

            for (Path source : sources) {
                fileCount++;
                String text = Files.readString(source);
                SemanticTokens tokens = handler.computeSemanticTokens(
                    source.toUri().toString(), pkg.toString(), text);

                assertFalse(tokens.getData().isEmpty(),
                    "No semantic tokens for " + source);
                assertCoverage(source, text, tokens);

                var data = tokens.getData();
                for (int i = 4; i < data.size(); i += 5) {
                    if ((data.get(i) & 1) != 0) declarationTokens++;
                }
            }
        }

        assertTrue(fileCount > 50,
            "Expected a substantial stdlib corpus, but found only " + fileCount + " files");
        assertTrue(declarationTokens > 0,
            "Expected AAST-based definition regions to produce declaration tokens");
    }

    /**
     * Asserts that every non-whitespace character of the source is covered by
     * a semantic token.
     */
    private static void assertCoverage(Path source, String text, SemanticTokens tokens) {
        String[] lines = text.split("\n", -1);
        boolean[][] covered = new boolean[lines.length][];
        for (int i = 0; i < lines.length; i++) {
            covered[i] = new boolean[lines[i].length()];
        }

        var data = tokens.getData();
        int line = 0, start = 0;
        for (int i = 0; i < data.size(); i += 5) {
            int dl = data.get(i);
            line += dl;
            start = (dl == 0) ? start + data.get(i + 1) : data.get(i + 1);
            int len = data.get(i + 2);
            for (int c = start; c < start + len; c++) {
                covered[line][c] = true;
            }
        }

        StringBuilder uncovered = new StringBuilder();
        for (int l = 0; l < lines.length; l++) {
            for (int c = 0; c < lines[l].length(); c++) {
                if (!Character.isWhitespace(lines[l].charAt(c)) && !covered[l][c]) {
                    uncovered.append(" line ").append(l).append(" col ").append(c)
                        .append(" '").append(lines[l].charAt(c)).append("'");
                }
            }
        }
        assertEquals("", uncovered.toString(),
            "Uncovered characters in " + source.getFileName() + ":");
    }
}
