package org.thyde.lsp;

import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link CompilerErrorParser} using the actual tyr output formats.
 */
public class CompilerErrorParserTest {

    @Test
    public void testCurrentFormatSingleLineMessage() {
        String output = """
            [error] @ tyr.io/src/logging/logger.tyr at 149:21
            [error] no viable alternative at input '{'
            """;

        List<Diagnostic> diagnostics = CompilerErrorParser.parse(output, "logger.tyr");

        assertEquals(1, diagnostics.size());
        Diagnostic d = diagnostics.get(0);
        // 1-indexed input, 0-indexed LSP positions
        assertEquals(148, d.getRange().getStart().getLine());
        assertEquals(20, d.getRange().getStart().getCharacter());
        assertEquals(148, d.getRange().getEnd().getLine());
        assertEquals(21, d.getRange().getEnd().getCharacter());
        assertEquals("no viable alternative at input '{'", d.getMessage().getLeft());
        assertEquals(DiagnosticSeverity.Error, d.getSeverity());
        assertEquals("Tyr Compiler", d.getSource());
    }

    @Test
    public void testCurrentFormatMultiLineMessage() {
        String output = """
            [error] @ logger.tyr at 150:13
            [error] rule testDef failed predicate: {$kind.text.equals("test")}?
            [error] second line of the message
            """;

        List<Diagnostic> diagnostics = CompilerErrorParser.parse(output, "logger.tyr");

        assertEquals(1, diagnostics.size());
        assertEquals("rule testDef failed predicate: {$kind.text.equals(\"test\")}?\nsecond line of the message",
            diagnostics.get(0).getMessage().getLeft());
    }

    @Test
    public void testLegacyRangeFormat() {
        String output = """
            [error] @ logger.tyr from 10:5 until 12:3
            [error] some compilation problem
            """;

        List<Diagnostic> diagnostics = CompilerErrorParser.parse(output, "logger.tyr");

        assertEquals(1, diagnostics.size());
        Diagnostic d = diagnostics.get(0);
        assertEquals(9, d.getRange().getStart().getLine());
        assertEquals(4, d.getRange().getStart().getCharacter());
        assertEquals(11, d.getRange().getEnd().getLine());
        assertEquals(2, d.getRange().getEnd().getCharacter());
        assertEquals("some compilation problem", d.getMessage().getLeft());
    }

    @Test
    public void testMultipleErrorsSeparatedByBlankLines() {
        String output = """
            [error] @ logger.tyr at 149:21
            [error] first problem

            [error] @ logger.tyr at 150:13
            [error] second problem
            """;

        List<Diagnostic> diagnostics = CompilerErrorParser.parse(output, "logger.tyr");

        assertEquals(2, diagnostics.size());
        assertEquals("first problem", diagnostics.get(0).getMessage().getLeft());
        assertEquals(149, diagnostics.get(1).getRange().getStart().getLine());
        assertEquals("second problem", diagnostics.get(1).getMessage().getLeft());
    }

    @Test
    public void testLocationWithoutMessage() {
        String output = """
            [error] @ logger.tyr at 149:21
            [error] @ logger.tyr at 150:13
            [error] second problem
            """;

        List<Diagnostic> diagnostics = CompilerErrorParser.parse(output, "logger.tyr");

        assertEquals(2, diagnostics.size());
        assertEquals("Compilation error", diagnostics.get(0).getMessage().getLeft());
        assertEquals("second problem", diagnostics.get(1).getMessage().getLeft());
    }

    @Test
    public void testFiltersByTargetFileName() {
        String output = """
            [error] @ tyr.io/src/logging/logger.tyr at 149:21
            [error] problem in logger
            [error] @ tyr.io/src/other/other.tyr at 1:1
            [error] problem in other
            """;

        List<Diagnostic> onlyLogger = CompilerErrorParser.parse(output, "logger.tyr");
        assertEquals(1, onlyLogger.size());
        assertEquals("problem in logger", onlyLogger.get(0).getMessage().getLeft());

        List<Diagnostic> all = CompilerErrorParser.parse(output, null);
        assertEquals(2, all.size());
    }

    @Test
    public void testEmptyAndNullOutput() {
        assertTrue(CompilerErrorParser.parse(null, "logger.tyr").isEmpty());
        assertTrue(CompilerErrorParser.parse("", "logger.tyr").isEmpty());
        assertTrue(CompilerErrorParser.parse("no errors here", "logger.tyr").isEmpty());
    }

    @Test
    public void testNonErrorOutputIsIgnored() {
        String output = """
            [INFO] Running tests for project: /tmp/project
            --{ compiled }-{ errors: 0 }--
            === end test: success ===
            """;

        assertTrue(CompilerErrorParser.parse(output, "logger.tyr").isEmpty());
    }
}
