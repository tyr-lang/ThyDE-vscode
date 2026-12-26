package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link TestHoverHandler}: parsing of tyr test output,
 * line-based formatting and truncation, and hover content for test tokens.
 */
public class TestHoverHandlerTest {

    private static final String URI = "file:///test.tyr";

    @Test
    @DisplayName("Parses per-test output sections for passed and failed tests")
    void testParseTestOutput() {
        String raw = """
            --{ compiled }-{ ok }--

            Running 2 tests in 1 jobs
            [>- start pkg.T test passes -<]
            hello from passing test
            === end test: success ===

            [>- start pkg.T test fails -<]
            boom
            === end test: failure ===

            --{ tested }-{ success: 1 all: 2 }--
            """;

        Map<String, String> result = TestHoverHandler.parseTestOutput(raw);

        assertEquals("1|hello from passing test", result.get("passes"));
        assertEquals("1|hello from passing test", result.get("pkg.T.passes"));
        assertEquals("1|boom", result.get("fails"));
        assertEquals("1|boom", result.get("pkg.T.fails"));
    }

    @Test
    @DisplayName("Test names with spaces are parsed correctly")
    void testParseNamesWithSpaces() {
        String raw = "[>- start pkg.T test same elements -<]\nout\n=== end test: success ===\n";
        Map<String, String> result = TestHoverHandler.parseTestOutput(raw);
        assertEquals("1|out", result.get("same elements"));
        assertEquals("1|out", result.get("pkg.T.same elements"));
    }

    @Test
    @DisplayName("Trailing newline is a blank line: hello is one line, hello\\n is two")
    void testTrailingNewlineIsBlankLine() {
        String oneLine = "[>- start pkg.T test a -<]\nhello\n=== end test: success ===\n";
        assertEquals("1|hello", TestHoverHandler.parseTestOutput(oneLine).get("a"));

        String twoLines = "[>- start pkg.T test b -<]\nhello\n\n=== end test: success ===\n";
        assertEquals("1|hello\n2|", TestHoverHandler.parseTestOutput(twoLines).get("b"));
    }

    @Test
    @DisplayName("Section without content lines yields no output")
    void testBlankSectionHasNoOutput() {
        String raw = "[>- start pkg.T test empty -<]\n\n=== end test: success ===\n";
        assertEquals("", TestHoverHandler.parseTestOutput(raw).get("empty"));
    }

    @Test
    @DisplayName("Output is truncated in lines with original, zero-padded line numbers")
    void testTruncationKeepsOriginalLineNumbers() {
        StringBuilder raw = new StringBuilder("[>- start pkg.T test long -<]\n");
        for (int i = 1; i <= 120; i++) {
            raw.append("line ").append(i).append('\n');
        }
        raw.append("=== end test: success ===\n");

        String retained = TestHoverHandler.parseTestOutput(raw.toString()).get("long");

        assertNotNull(retained);
        assertTrue(retained.startsWith("[...]\n"), "truncation marker missing");

        String[] lines = retained.split("\n");
        assertEquals(TestHoverHandler.MAX_OUTPUT_LINES + 1, lines.length,
            "expected marker plus retained lines");

        // 120 total lines -> width 3, last 100 lines are numbered 21..120
        assertEquals("021|line 21", lines[1]);
        assertEquals("120|line 120", lines[lines.length - 1]);
    }

    @Test
    @DisplayName("Hover shows status and retained output")
    void testHover() {
        TestHoverHandler handler = new TestHoverHandler();
        Range range = new Range(new Position(2, 2), new Position(5, 3));
        handler.update(URI,
            List.of(new TestHoverHandler.TestRegion(range, "pkg.T.use", "use")),
            Map.of("use", "1|some output\n2|more output",
                "pkg.T.use", "1|some output\n2|more output"),
            Map.of("use", SemanticTokensHandler.T_TEST_PASS, "pkg.T.use", SemanticTokensHandler.T_TEST_PASS));

        Hover hover = handler.hover(URI, new Position(3, 5));
        assertNotNull(hover);
        String markdown = hover.getContents().getRight().getValue();
        assertTrue(markdown.contains("use"));
        assertTrue(markdown.contains("Passed"));
        assertTrue(markdown.contains("1|some output"));
        assertTrue(markdown.contains("2|more output"));

        assertNull(handler.hover(URI, new Position(10, 0)),
            "hover outside test region must be null");
    }

    @Test
    @DisplayName("Failed test hover shows Failed status and output")
    void testHoverFailed() {
        TestHoverHandler handler = new TestHoverHandler();
        Range range = new Range(new Position(0, 0), new Position(2, 1));
        handler.update(URI,
            List.of(new TestHoverHandler.TestRegion(range, "pkg.T.bad", "bad")),
            Map.of("bad", "1|failure details", "pkg.T.bad", "1|failure details"),
            Map.of("bad", SemanticTokensHandler.T_TEST_FAIL, "pkg.T.bad", SemanticTokensHandler.T_TEST_FAIL));

        Hover hover = handler.hover(URI, new Position(1, 1));
        assertNotNull(hover);
        String markdown = hover.getContents().getRight().getValue();
        assertTrue(markdown.contains("Failed"));
        assertTrue(markdown.contains("failure details"));
    }

    @Test
    @DisplayName("Test without output still shows its status")
    void testHoverWithoutOutput() {
        TestHoverHandler handler = new TestHoverHandler();
        Range range = new Range(new Position(0, 0), new Position(2, 1));
        handler.update(URI,
            List.of(new TestHoverHandler.TestRegion(range, "pkg.T.empty", "empty")),
            Map.of("empty", "", "pkg.T.empty", ""),
            Map.of("empty", SemanticTokensHandler.T_TEST_SKIP, "pkg.T.empty", SemanticTokensHandler.T_TEST_SKIP));

        Hover hover = handler.hover(URI, new Position(1, 1));
        assertNotNull(hover);
        String markdown = hover.getContents().getRight().getValue();
        assertTrue(markdown.contains("Skipped"));
        assertFalse(markdown.contains("```"), "no code block without output");
    }
}
