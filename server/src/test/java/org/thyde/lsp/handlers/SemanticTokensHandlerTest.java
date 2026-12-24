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
    private static final int T_CLASS = 3;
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
    private static final int T_COMMENT = 24;
    private static final int T_STRING = 25;
    private static final int T_NUMBER = 26;
    private static final int T_OPERATOR = 27;
    private static final int T_OP_PLACEMENT = 28;
    private static final int T_OP_EXTENDS = 29;
    private static final int T_OP_ASSIGN = 30;
    private static final int T_OP_VARARGS = 31;
    private static final int T_PLACEMENT_TARGET = 40;
    private static final int T_PUNCTUATION = 41;

    // ===== Legend Tests =====

    @Nested
    @DisplayName("Legend Tests")
    class LegendTests {

        @Test
        @DisplayName("Legend has 42 token types")
        void testLegendHas42TokenTypes() {
            SemanticTokensLegend legend = SemanticTokensHandler.LEGEND;
            assertNotNull(legend);
            assertEquals(42, legend.getTokenTypes().size());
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
            assertEquals(T_PLACEMENT_TARGET, data.get(3));  // first msg
            assertEquals(T_OP_PLACEMENT, data.get(8));       // :=
            assertEquals(T_VARIABLE, data.get(13));          // second msg is the parameter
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
        @DisplayName("Literal keywords (true, false, null) are classified correctly")
        void testLiteralKeywords() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "true false null");
            assertEquals(3 * 5, tokens.getData().size());
            for (int i = 0; i < tokens.getData().size(); i += 5) {
                assertEquals(T_KW_LITERAL, tokens.getData().get(i + 3));
            }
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
        @DisplayName("Brackets () [] {} produce no tokens (VS Code bracket rainbow)")
        void testBracketsExcluded() {
            SemanticTokens tokens = handler.computeSemanticTokens(
                "file:///test.tyr", "/tmp", "(a)[b]{c}");
            // Only the three identifiers are tokenized; brackets are skipped
            assertEquals(3 * 5, tokens.getData().size());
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
}
