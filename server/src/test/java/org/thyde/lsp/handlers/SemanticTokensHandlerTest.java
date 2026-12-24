package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.SemanticTokens;
import org.eclipse.lsp4j.SemanticTokensLegend;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link SemanticTokensHandler} with the granular token type system.
 * Tests tokenization of all language constructs without requiring AAST files.
 */
public class SemanticTokensHandlerTest {

    private final SemanticTokensHandler handler = new SemanticTokensHandler();

    // Token type indices (must match SemanticTokensHandler)
    private static final int T_VARIABLE = 0;
    private static final int T_FUNCTION = 1;
    private static final int T_CLASS = 3;
    private static final int T_PARAMETER = 7;
    private static final int T_TYPE = 10;
    private static final int T_KW_STORAGE = 11;
    private static final int T_KW_TYPE_DECL = 12;
    private static final int T_KW_VISIBILITY = 13;
    private static final int T_KW_CONTROL = 14;
    private static final int T_KW_LITERAL = 15;
    private static final int T_KW_DEF = 16;
    private static final int T_KW_NEW = 17;
    private static final int T_KW_DELETE = 18;
    private static final int T_KW_MEMBER = 19;
    private static final int T_KW_AS = 22;
    private static final int T_KW_BOOL = 44;
    private static final int T_COMMENT = 24;
    private static final int T_STRING = 25;
    private static final int T_NUMBER = 26;
    private static final int T_OPERATOR = 27;
    private static final int T_OP_PLACEMENT = 28;
    private static final int T_OP_EXTENDS = 29;
    private static final int T_OP_ASSIGN = 30;
    private static final int T_OP_VARARGS = 31;
    private static final int T_OP_DEFINITION = 32;
    private static final int T_PLACEMENT_TARGET = 40;
    private static final int T_PUNCTUATION = 41;
    private static final int T_BRACKET = 42;
    private static final int T_NUMBER_SUFFIX = 43;

    // ===== Legend Tests =====

    @Nested
    @DisplayName("Legend Tests")
    class LegendTests {

        @Test
        @DisplayName("Legend has 45 token types")
        void testLegendHas45TokenTypes() {
            SemanticTokensLegend legend = SemanticTokensHandler.LEGEND;
            assertNotNull(legend);
            assertEquals(45, legend.getTokenTypes().size());
        }

        @Test
        @DisplayName("Legend has declaration modifier")
        void testLegendHasDeclarationModifier() {
            SemanticTokensLegend legend = SemanticTokensHandler.LEGEND;
            assertEquals(1, legend.getTokenModifiers().size());
            assertEquals("declaration", legend.getTokenModifiers().get(0));
        }

        @Test
        @DisplayName("Token types include keyword subcategories")
        void testKeywordSubcategories() {
            List<String> types = SemanticTokensHandler.TOKEN_TYPES;
            assertTrue(types.contains("keyword.storage"));
            assertTrue(types.contains("keyword.typeDecl"));
            assertTrue(types.contains("keyword.visibility"));
            assertTrue(types.contains("keyword.control"));
            assertTrue(types.contains("keyword.literal"));
            assertTrue(types.contains("keyword.member"));
            assertTrue(types.contains("keyword.as"));
        }

        @Test
        @DisplayName("Token types include operator subcategories")
        void testOperatorSubcategories() {
            List<String> types = SemanticTokensHandler.TOKEN_TYPES;
            assertTrue(types.contains("operator.placement"));
            assertTrue(types.contains("operator.extends"));
            assertTrue(types.contains("operator.assign"));
            assertTrue(types.contains("operator.varargs"));
        }
    }

    // ===== Placement Target Tests =====

    @Nested
    @DisplayName("Placement Target")
    class PlacementTargetTests {

        @Test
        @DisplayName("Identifier before ':=' is a placement target, not a parameter")
        void testPlacementTarget() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "msg := msg : String = \"dead code\"");
            var data = tokens.getData();
            assertEquals(T_PLACEMENT_TARGET, data.get(3));  // first msg: placement target
            assertEquals(T_OP_PLACEMENT, data.get(8));       // :=
            assertEquals(T_PARAMETER, data.get(13));         // second msg: parameter definition
            assertEquals(1, data.get(14) & 1);               // parameter carries declaration modifier
        }

        @Test
        @DisplayName("Constructor placement: first ID is the placement target, second ID is the parameter definition")
        void testConstructorPlacementParameter() {
            String code = "private new(msg := msg : String = \"\");";
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", code);
            var data = tokens.getData();

            // Decode the delta-encoded tokens into absolute positions
            List<int[]> decoded = new java.util.ArrayList<>();
            int line = 0, start = 0;
            for (int i = 0; i < data.size(); i += 5) {
                line += data.get(i);
                start = (data.get(i) == 0) ? start + data.get(i + 1) : data.get(i + 1);
                decoded.add(new int[]{line, start, data.get(i + 2), data.get(i + 3), data.get(i + 4)});
            }

            int firstMsgCol = code.indexOf("msg");
            int secondMsgCol = code.indexOf("msg", firstMsgCol + 1);

            int[] firstMsg = findTokenAt(decoded, 0, firstMsgCol);
            assertEquals(T_PLACEMENT_TARGET, firstMsg[3], "first msg must be the placement target");
            assertEquals(1, firstMsg[4] & 1, "placement target carries declaration modifier");

            int[] secondMsg = findTokenAt(decoded, 0, secondMsgCol);
            assertEquals(T_PARAMETER, secondMsg[3], "second msg must be the parameter definition");
            assertEquals(1, secondMsg[4] & 1, "parameter definition carries declaration modifier");
        }

        @Test
        @DisplayName("Placement use without type ascription stays a variable use")
        void testPlacementUseIsNotParameter() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "var y := foo");
            var data = tokens.getData();
            // var | y | := | foo — foo follows ':=' but has no ': Type'
            assertEquals(T_VARIABLE, data.get(18));
            assertEquals(0, data.get(19) & 1);
        }

        @Test
        @DisplayName("Placement target carries declaration modifier")
        void testPlacementTargetModifier() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "msg := 5");
            var data = tokens.getData();
            assertEquals(T_PLACEMENT_TARGET, data.get(3));
            assertEquals(1, data.get(4) & 1);
        }

        @Test
        @DisplayName("Token types include placementTarget")
        void testPlacementTargetInLegend() {
            assertEquals("placementTarget", SemanticTokensHandler.TOKEN_TYPES.get(40));
        }
    }

    // ===== Definition and Call Tests =====

    @Nested
    @DisplayName("Definition and Call Context")
    class DefinitionCallTests {

        @Test
        @DisplayName("'var r = ...' declares r and '=' is a definition operator")
        void testVarDefinition() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "var r = 5");
            var data = tokens.getData();
            // var, r, =, 5
            assertEquals(4 * 5, data.size());
            assertEquals(T_VARIABLE, data.get(8));          // r
            assertEquals(1, data.get(9) & 1);               // r is a declaration
            assertEquals(T_OP_DEFINITION, data.get(13));    // = in definition context
        }

        @Test
        @DisplayName("'x = 5' is a plain assignment")
        void testPlainAssignment() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "x = 5");
            var data = tokens.getData();
            assertEquals(T_VARIABLE, data.get(3));          // x
            assertEquals(0, data.get(4) & 1);               // x is a use
            assertEquals(T_OP_ASSIGN, data.get(8));         // = is assignment
        }

        @Test
        @DisplayName("Call targets are functions with no declaration modifier")
        void testCallTarget() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "var r = char(1)\nreturn char(2)");
            var data = tokens.getData();
            int functionTokens = 0;
            for (int i = 0; i < data.size(); i += 5) {
                if (data.get(i + 3) == T_FUNCTION) {
                    functionTokens++;
                    assertEquals(0, data.get(i + 4) & 1, "call target must not be a declaration");
                }
            }
            // Both 'char' occurrences, independent of context
            assertEquals(2, functionTokens);
        }

        @Test
        @DisplayName("'new Foo()' does not classify Foo as a call")
        void testNewIsNotCall() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "new Foo()");
            var data = tokens.getData();
            for (int i = 0; i < data.size(); i += 5) {
                assertNotEquals(T_FUNCTION, data.get(i + 3));
            }
        }

        @Test
        @DisplayName("'def foo()' declares foo, not a call")
        void testDefIsNotCall() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "def foo() = 5");
            var data = tokens.getData();
            // def, foo, (, ), =, 5
            assertEquals(6 * 5, data.size());
            assertEquals(T_FUNCTION, data.get(8));          // foo: function
            assertEquals(1, data.get(9) & 1);               // foo is a declaration
            assertEquals(T_BRACKET, data.get(13));          // (
            assertEquals(T_BRACKET, data.get(18));          // )
            assertEquals(T_OP_DEFINITION, data.get(23));    // = after definition
        }
    }

    // ===== Number Suffix Tests =====

    @Nested
    @DisplayName("Number Type Suffixes")
    class NumberSuffixTests {

        @Test
        @DisplayName("Type suffix is split into its own token")
        void testNumberSuffixSplit() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "0x1fu8 42 3.14f");
            var data = tokens.getData();
            // 0x1f (number), u8 (suffix), 42 (number), 3.14 (number), f (suffix)
            assertEquals(5 * 5, data.size());
            assertEquals(T_NUMBER, data.get(3));
            assertEquals(T_NUMBER_SUFFIX, data.get(8));
            assertEquals(T_NUMBER, data.get(13));
            assertEquals(T_NUMBER, data.get(18));
            assertEquals(T_NUMBER_SUFFIX, data.get(23));
        }

        @Test
        @DisplayName("Hex literal ending in f is not split (f is a hex digit)")
        void testHexEndingInF() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "0xff");
            var data = tokens.getData();
            assertEquals(5, data.size());
            assertEquals(T_NUMBER, data.get(3));
        }

        @Test
        @DisplayName("Hex literal is matched in full, not cut to '0'")
        void testHexLiteralFullMatch() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "0x80u8");
            var data = tokens.getData();
            // 0x80 (number), u8 (suffix) — no identifier token may appear
            assertEquals(2 * 5, data.size());
            assertEquals(T_NUMBER, data.get(3));
            assertEquals(T_NUMBER_SUFFIX, data.get(8));
        }
    }

    // ===== Coverage Tests =====

    @Nested
    @DisplayName("Coverage — no uncolored characters")
    class CoverageTests {

        @Test
        @DisplayName("Every non-whitespace character is covered by a token")
        void testFullCoverage() {
            String code = String.join("\n",
                "public class Foo <: Bar[baz] {",
                "    private var x : Iterator[int];",
                "    public new(x := x : String = \"\")",
                "    public delete {",
                "        delete x",
                "    }",
                "    def foo(a: int) : bool = a == 0x1fu8",
                "    // line comment",
                "    /** doc @note tag */",
                "    var s = \"str\" + 'c' + 42 + 3.14",
                "    if (x != null) { return foo(1, 2) }",
                "    var y := foo",
                "}");
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", code);
            String[] lines = code.split("\n", -1);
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
            assertEquals("", uncovered.toString(), "Uncovered characters:" + uncovered);
        }

        @Test
        @DisplayName("Multi-line triple-quoted strings: opening, content and closing lines are string tokens")
        void testMultiLineTripleQuotedString() {
            String code = "var s = \"\"\"\nmore stuff!\n\"\"\"";
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", code);
            var data = tokens.getData();

            List<int[]> decoded = new java.util.ArrayList<>();
            int line = 0, start = 0;
            for (int i = 0; i < data.size(); i += 5) {
                line += data.get(i);
                start = (data.get(i) == 0) ? start + data.get(i + 1) : data.get(i + 1);
                decoded.add(new int[]{line, start, data.get(i + 2), data.get(i + 3), data.get(i + 4)});
            }

            int[] opening = findTokenAt(decoded, 0, 8);
            assertEquals(T_STRING, opening[3], "opening '\"\"\"' must be a string token");
            assertEquals(3, opening[2]);

            int[] content = findTokenAt(decoded, 1, 0);
            assertEquals(T_STRING, content[3], "content line must be a string token");
            assertEquals("more stuff!".length(), content[2]);

            int[] closing = findTokenAt(decoded, 2, 0);
            assertEquals(T_STRING, closing[3], "closing '\"\"\"' must be a string token");
            assertEquals(3, closing[2]);
        }
    }

    // ===== Edge Case Tests =====

    @Nested
    @DisplayName("Edge Cases")
    class EdgeCaseTests {

        @Test
        @DisplayName("Null document text returns empty tokens")
        void testNullDocumentText() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", null);
            assertNotNull(tokens);
            assertTrue(tokens.getData().isEmpty());
        }

        @Test
        @DisplayName("Empty document text returns empty tokens")
        void testEmptyDocumentText() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "");
            assertNotNull(tokens);
            assertTrue(tokens.getData().isEmpty());
        }
    }

    // ===== Keyword Subcategory Tests =====

    @Nested
    @DisplayName("Keyword Subcategories")
    class KeywordTests {

        @Test
        @DisplayName("Storage keywords (var, val, let) are classified correctly")
        void testStorageKeywords() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "var val let");
            assertEquals(3 * 5, tokens.getData().size());
            for (int i = 0; i < tokens.getData().size(); i += 5) {
                assertEquals(T_KW_STORAGE, tokens.getData().get(i + 3));
            }
        }

        @Test
        @DisplayName("Type declaration keywords are classified correctly")
        void testTypeDeclKeywords() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "type class interface enum property");
            assertEquals(5 * 5, tokens.getData().size());
            for (int i = 0; i < tokens.getData().size(); i += 5) {
                assertEquals(T_KW_TYPE_DECL, tokens.getData().get(i + 3));
            }
        }

        @Test
        @DisplayName("Visibility keywords are classified correctly")
        void testVisibilityKeywords() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "public private protected override");
            assertEquals(4 * 5, tokens.getData().size());
            for (int i = 0; i < tokens.getData().size(); i += 5) {
                assertEquals(T_KW_VISIBILITY, tokens.getData().get(i + 3));
            }
        }

        @Test
        @DisplayName("Control flow keywords are classified correctly")
        void testControlFlowKeywords() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "if else while return");
            assertEquals(4 * 5, tokens.getData().size());
            for (int i = 0; i < tokens.getData().size(); i += 5) {
                assertEquals(T_KW_CONTROL, tokens.getData().get(i + 3));
            }
        }

        @Test
        @DisplayName("Literal keywords: true/false are bool literals (44), null is keyword.literal (15)")
        void testLiteralKeywords() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "true false null");
            assertEquals(3 * 5, tokens.getData().size());
            assertEquals(T_KW_BOOL, tokens.getData().get(3));     // true
            assertEquals(T_KW_BOOL, tokens.getData().get(8));     // false
            assertEquals(T_KW_LITERAL, tokens.getData().get(13)); // null
        }

        @Test
        @DisplayName("def keyword is classified correctly")
        void testDefKeyword() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "def");
            assertEquals(5, tokens.getData().size());
            assertEquals(T_KW_DEF, tokens.getData().get(3));
        }

        @Test
        @DisplayName("new keyword is classified correctly")
        void testNewKeyword() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "new");
            assertEquals(5, tokens.getData().size());
            assertEquals(T_KW_NEW, tokens.getData().get(3));
        }

        @Test
        @DisplayName("delete keyword is classified correctly")
        void testDeleteKeyword() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "delete");
            assertEquals(5, tokens.getData().size());
            assertEquals(T_KW_DELETE, tokens.getData().get(3));
        }

        @Test
        @DisplayName(": (as keyword) is classified correctly")
        void testAsKeyword() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", ":");
            assertEquals(5, tokens.getData().size());
            assertEquals(T_KW_AS, tokens.getData().get(3));
        }
    }

    // ===== Member Access Context Tests =====

    @Nested
    @DisplayName("Member Access Context")
    class MemberAccessTests {

        @Test
        @DisplayName(".class is classified as member access, not type declaration")
        void testDotClass() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "this.class");
            var data = tokens.getData();
            // Should have: 'this' (variable), '.' (operator), 'class' (member)
            assertTrue(data.size() >= 15, "Should have at least 3 tokens");
            // Find the 'class' token (should be the last one)
            boolean foundMember = false;
            for (int i = 0; i < data.size(); i += 5) {
                int tokenType = data.get(i + 3);
                if (tokenType == T_KW_MEMBER) {
                    foundMember = true;
                }
            }
            assertTrue(foundMember, "Expected a member-access 'class' token");
        }

        @Test
        @DisplayName(".delete is classified as member access")
        void testDotDelete() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "obj.delete");
            var data = tokens.getData();
            boolean foundMember = false;
            for (int i = 0; i < data.size(); i += 5) {
                if (data.get(i + 3) == T_KW_MEMBER) {
                    foundMember = true;
                }
            }
            assertTrue(foundMember, "Expected a member-access 'delete' token");
        }

        @Test
        @DisplayName("class without dot is type declaration keyword")
        void testClassWithoutDot() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "class");
            assertEquals(5, tokens.getData().size());
            assertEquals(T_KW_TYPE_DECL, tokens.getData().get(3));
        }
    }

    // ===== Operator Subcategory Tests =====

    @Nested
    @DisplayName("Operator Subcategories")
    class OperatorTests {

        @Test
        @DisplayName(":= is classified as placement operator with declaration modifier")
        void testPlacementOperator() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", ":=");
            assertEquals(5, tokens.getData().size());
            assertEquals(T_OP_PLACEMENT, tokens.getData().get(3));
            int modifiers = tokens.getData().get(4);
            assertEquals(1, modifiers & 1, "Placement should have declaration modifier");
        }

        @Test
        @DisplayName("<: is classified as extends operator")
        void testExtendsOperator() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "<:");
            assertEquals(5, tokens.getData().size());
            assertEquals(T_OP_EXTENDS, tokens.getData().get(3));
        }

        @Test
        @DisplayName("= is classified as assign operator")
        void testAssignOperator() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "=");
            assertEquals(5, tokens.getData().size());
            assertEquals(T_OP_ASSIGN, tokens.getData().get(3));
        }

        @Test
        @DisplayName(".. is classified as varargs operator")
        void testVarargsOperator() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "..");
            assertEquals(5, tokens.getData().size());
            assertEquals(T_OP_VARARGS, tokens.getData().get(3));
        }

        @Test
        @DisplayName("General operators like + are classified correctly")
        void testGeneralOperator() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "+");
            assertEquals(5, tokens.getData().size());
            assertEquals(T_OPERATOR, tokens.getData().get(3));
        }

        @Test
        @DisplayName("Brackets () [] {} get bracket tokens")
        void testBracketsTokenized() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "(a)[b]{c}");
            var data = tokens.getData();
            // ( a ) [ b ] { c } — 9 tokens; token k has its type at index k*5+3
            assertEquals(9 * 5, data.size());
            int[] expected = {
                T_BRACKET, T_VARIABLE, T_BRACKET,
                T_BRACKET, T_VARIABLE, T_BRACKET,
                T_BRACKET, T_VARIABLE, T_BRACKET
            };
            for (int k = 0; k < expected.length; k++) {
                assertEquals(expected[k], data.get(k * 5 + 3), "token " + k);
            }
        }

        @Test
        @DisplayName("Comma and semicolon are punctuation tokens")
        void testPunctuation() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "a, b;");
            var data = tokens.getData();
            assertEquals(4 * 5, data.size());
            assertEquals(T_VARIABLE, data.get(3));       // a
            assertEquals(T_PUNCTUATION, data.get(8));    // ,
            assertEquals(T_VARIABLE, data.get(13));      // b
            assertEquals(T_PUNCTUATION, data.get(18));   // ;
        }

        @Test
        @DisplayName("Punctuation breaks up operator groups")
        void testPunctuationBreaksOperatorGroup() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "a++;");
            var data = tokens.getData();
            assertEquals(3 * 5, data.size());
            assertEquals(T_VARIABLE, data.get(3));       // a
            assertEquals(T_OPERATOR, data.get(8));       // ++
            assertEquals(T_PUNCTUATION, data.get(13));   // ;
        }

        @Test
        @DisplayName("Operator after def is classified as operator.definition")
        void testOperatorDefinition() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "def +");
            var data = tokens.getData();
            // Find the '+' operator token — should be T_OP_DEFINITION (32)
            boolean foundDefOp = false;
            for (int i = 0; i < data.size(); i += 5) {
                int tokenType = data.get(i + 3);
                if (tokenType == 32) { // T_OP_DEFINITION
                    foundDefOp = true;
                }
            }
            assertTrue(foundDefOp, "Expected operator.definition token type");
        }
    }

    // ===== Literal Tests =====

    @Nested
    @DisplayName("Literal Tests")
    class LiteralTests {

        @Test
        @DisplayName("String literal is classified correctly")
        void testString() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "\"hello\"");
            assertEquals(5, tokens.getData().size());
            assertEquals(T_STRING, tokens.getData().get(3));
        }

        @Test
        @DisplayName("Character literal is classified as string")
        void testChar() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "'a'");
            assertEquals(5, tokens.getData().size());
            assertEquals(T_STRING, tokens.getData().get(3));
        }

        @Test
        @DisplayName("Integer literal is classified as number")
        void testInteger() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "42");
            assertEquals(5, tokens.getData().size());
            assertEquals(T_NUMBER, tokens.getData().get(3));
        }

        @Test
        @DisplayName("Float literal is classified as number")
        void testFloat() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "3.14");
            assertEquals(5, tokens.getData().size());
            assertEquals(T_NUMBER, tokens.getData().get(3));
        }

        @Test
        @DisplayName("Comment is classified correctly")
        void testComment() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "// comment");
            assertEquals(5, tokens.getData().size());
            assertEquals(T_COMMENT, tokens.getData().get(3));
        }

        @Test
        @DisplayName("Doc comment is classified as comment.doc (35)")
        void testDocComment() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "/** doc */");
            assertFalse(tokens.getData().isEmpty());
            boolean foundDocComment = false;
            var data = tokens.getData();
            for (int i = 0; i < data.size(); i += 5) {
                if (data.get(i + 3) == 35) { // T_COMMENT_DOC
                    foundDocComment = true;
                }
            }
            assertTrue(foundDocComment, "Expected comment.doc token type");
        }

        @Test
        @DisplayName("Doc comment tag @note is classified as comment.tag (34)")
        void testDocCommentTag() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "/** @note something */");
            assertFalse(tokens.getData().isEmpty());
            boolean foundTag = false;
            var data = tokens.getData();
            for (int i = 0; i < data.size(); i += 5) {
                if (data.get(i + 3) == 34) { // T_COMMENT_TAG
                    foundTag = true;
                }
            }
            assertTrue(foundTag, "Expected comment.tag token type");
        }
    }

    // ===== Encoding Tests =====

    @Nested
    @DisplayName("Encoding Tests")
    class EncodingTests {

        @Test
        @DisplayName("Encoded data size is multiple of 5")
        void testDataSizeMultipleOfFive() {
            String code = "public class Foo { def bar(x: int): int = x }";
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", code);
            assertEquals(0, tokens.getData().size() % 5);
        }

        @Test
        @DisplayName("Complex program produces tokens")
        void testComplexProgram() {
            String code = """
                public class Object <: observablePointer {
                    public delete { return }
                    public type def := (this: Object): bool =
                        if (null == this) false
                        else cls == this.class
                }
                """;
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", code);
            assertFalse(tokens.getData().isEmpty());
            assertEquals(0, tokens.getData().size() % 5);
            assertTrue(tokens.getData().size() > 100, "Should produce many tokens");
        }
    }

    @Test
    @DisplayName("'<:=' is one operator: definition after 'def', extends check in use")
    void testMultiCharOperator() {
        // 'def <:=' must be a single operator.definition token of length 3
        SemanticTokens tokens = handler.computeSemanticTokens(
            "file:///test.tyr", "/tmp", "def <:=");
        var data = tokens.getData();
        assertEquals(2 * 5, data.size());
        assertEquals(3, data.get(7));               // length of '<:='
        assertEquals(T_OP_DEFINITION, data.get(8));

        // 'def <:<' must likewise be one token of length 3
        tokens = handler.computeSemanticTokens("file:///test.tyr", "/tmp", "def <:<");
        data = tokens.getData();
        assertEquals(2 * 5, data.size());
        assertEquals(3, data.get(7));
        assertEquals(T_OP_DEFINITION, data.get(8));

        // use: 'x <:= T' must be a single extends token of length 3
        tokens = handler.computeSemanticTokens("file:///test.tyr", "/tmp", "x <:= T");
        data = tokens.getData();
        assertEquals(T_OP_EXTENDS, data.get(8));
        assertEquals(3, data.get(7));

        // 'x :<:= T': ':' is 'as', then '<:=' is one extends token
        tokens = handler.computeSemanticTokens("file:///test.tyr", "/tmp", "x :<:= T");
        data = tokens.getData();
        assertEquals(T_KW_AS, data.get(8));         // ':'
        assertEquals(T_OP_EXTENDS, data.get(13));   // '<:='
        assertEquals(3, data.get(12));
    }

    /**
     * Find the decoded token covering the given absolute position.
     * Each entry is {line, startChar, length, tokenType, modifiers}.
     */
    private static int[] findTokenAt(List<int[]> decoded, int line, int startChar) {
        for (int[] token : decoded) {
            if (token[0] == line && token[1] <= startChar && startChar < token[1] + token[2]) {
                return token;
            }
        }
        return fail("No token at line " + line + " col " + startChar);
    }
}
