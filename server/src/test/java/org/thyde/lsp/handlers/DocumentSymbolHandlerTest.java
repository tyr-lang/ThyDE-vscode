package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.DocumentSymbol;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.SymbolKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link DocumentSymbolHandler}, using the test projects
 * with their checked-in AAST.
 */
public class DocumentSymbolHandlerTest {

    private static final Path PROJECT = Path.of("../test-projects/conformance-test").toAbsolutePath().normalize();
    private static final Path STDLIB = Path.of("../test-projects/stdlib/test").toAbsolutePath().normalize();

    private final DocumentSymbolHandler handler = new DocumentSymbolHandler();

    @Test
    @DisplayName("mar.tyr: type T with field, constructor, method and test as children")
    void testMarTypeSymbols() throws Exception {
        assertTrue(Files.exists(PROJECT.resolve("out.aast.sg")), "AAST file missing");
        Path source = PROJECT.resolve("src/mar.tyr");
        String text = Files.readString(source);

        List<DocumentSymbol> symbols = handler.getDocumentSymbols(
            source.toUri().toString(), PROJECT.toString(), text);

        DocumentSymbol t = find(symbols, "T");
        assertNotNull(t, "Expected type T in the outline, got: " + names(symbols));
        assertEquals(SymbolKind.Struct, t.getKind());
        assertNotNull(t.getChildren(), "Type T must have children");
        assertEquals(List.of("x", "new", "init", "use"),
            t.getChildren().stream().map(DocumentSymbol::getName).collect(Collectors.toList()));
        assertEquals(SymbolKind.Field, find(t.getChildren(), "x").getKind());
        assertEquals(SymbolKind.Constructor, find(t.getChildren(), "new").getKind());
        assertEquals(SymbolKind.Method, find(t.getChildren(), "init").getKind());
        assertEquals(SymbolKind.Method, find(t.getChildren(), "use").getKind());

        for (DocumentSymbol symbol : symbols) {
            assertSelectionInsideRange(symbol);
        }
        for (DocumentSymbol symbol : t.getChildren()) {
            assertSelectionInsideRange(symbol);
        }
    }

    @Test
    @DisplayName("Without AAST the outline is empty")
    void testNoAAST() throws Exception {
        Path source = PROJECT.resolve("src/mar.tyr");
        List<DocumentSymbol> symbols = handler.getDocumentSymbols(
            source.toUri().toString(), "/tmp/definitely-not-a-tyr-project", Files.readString(source));
        assertTrue(symbols.isEmpty());
    }

    @Test
    @DisplayName("stdlib Iterator.tyr: nested path, type with string-named tests")
    void testStdlibIteratorSymbols() throws Exception {
        assertTrue(Files.exists(STDLIB.resolve("out.aast.sg")), "AAST file missing");
        Path source = STDLIB.resolve("lang/container/iterator/Iterator.tyr");
        String text = Files.readString(source);

        List<DocumentSymbol> symbols = handler.getDocumentSymbols(
            source.toUri().toString(), STDLIB.toString(), text);

        DocumentSymbol iterator = find(symbols, "Iterator");
        assertNotNull(iterator, "Expected type Iterator, got: " + names(symbols));
        assertEquals(SymbolKind.Struct, iterator.getKind());
        assertNotNull(iterator.getChildren(), "Type Iterator must have children");
        assertEquals(7, iterator.getChildren().size(),
            "Expected 7 tests as children, got: " + names(iterator.getChildren()));
        for (DocumentSymbol child : iterator.getChildren()) {
            assertEquals(SymbolKind.Method, child.getKind());
            assertSelectionInsideRange(child);
        }
        assertEquals("same elements same iterator", iterator.getChildren().get(0).getName());
        assertSelectionInsideRange(iterator);
    }

    @Test
    @DisplayName("stdlib base64.tyr: type declared after with-imports")
    void testStdlibBase64Symbols() throws Exception {
        Path source = STDLIB.resolve("string/base64.tyr");
        String text = Files.readString(source);

        List<DocumentSymbol> symbols = handler.getDocumentSymbols(
            source.toUri().toString(), STDLIB.toString(), text);

        DocumentSymbol base64 = find(symbols, "base64encode");
        assertNotNull(base64, "Expected type base64encode, got: " + names(symbols));
        assertEquals(SymbolKind.Struct, base64.getKind());
        assertNotNull(base64.getChildren());
        assertFalse(base64.getChildren().isEmpty());
    }

    private static DocumentSymbol find(List<DocumentSymbol> symbols, String name) {
        if (symbols == null) {
            return null;
        }
        return symbols.stream().filter(s -> name.equals(s.getName())).findFirst().orElse(null);
    }

    private static List<String> names(List<DocumentSymbol> symbols) {
        return symbols.stream().map(DocumentSymbol::getName).collect(Collectors.toList());
    }

    private static void assertSelectionInsideRange(DocumentSymbol symbol) {
        Range range = symbol.getRange();
        Range selection = symbol.getSelectionRange();
        assertTrue(le(range.getStart(), selection.getStart()) && le(selection.getEnd(), range.getEnd()),
            "selectionRange must be inside range for " + symbol.getName());
    }

    private static boolean le(Position a, Position b) {
        return a.getLine() < b.getLine()
            || (a.getLine() == b.getLine() && a.getCharacter() <= b.getCharacter());
    }
}
