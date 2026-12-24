package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.*;
import ogss.common.java.api.Mode;
import tyr.tooling.sdk.ast.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Provides semantic tokens for Tyr files.
 *
 * Uses AAST (Abstract Annotated Syntax Tree) regions for accurate classification.
 * The AAST contains position information for all definitions and declarations,
 * allowing precise token classification without regex heuristics.
 *
 * Token types are granular: keyword subcategories (storage, typeDecl, visibility,
 * control, literal, def, new, delete, member), operator subcategories (placement,
 * extends, assign, varargs, definition), and comment variants (comment, comment.tag,
 * comment.doc).
 */
public class SemanticTokensHandler {

    // ===== Token types (45 total) =====
    public static final List<String> TOKEN_TYPES = List.of(
        "variable",           // 0
        "function",           // 1
        "method",             // 2
        "class",              // 3
        "interface",          // 4
        "enum",               // 5
        "enumMember",         // 6
        "parameter",          // 7
        "property",           // 8
        "namespace",          // 9
        "type",               // 10
        "keyword.storage",    // 11: var, val, let
        "keyword.typeDecl",   // 12: type, class, interface, enum, property
        "keyword.visibility", // 13: public, private, protected, override
        "keyword.control",    // 14: if, else, while, do, switch, try, catch, finally, throw, return, break, continue
        "keyword.literal",    // 15: true, false, null
        "keyword.def",        // 16: def
        "keyword.new",        // 17: new
        "keyword.delete",     // 18: delete (call)
        "keyword.member",     // 19: class/type/delete/new after '.'
        "keyword.with",       // 20: with
        "keyword.extern",     // 21: extern
        "keyword.as",         // 22: : (the 'as' keyword in Tyr)
        "keyword.test",       // 23: test
        "comment",            // 24: regular comments
        "string",             // 25
        "number",             // 26
        "operator",           // 27: general operators
        "operator.placement", // 28: :=
        "operator.extends",   // 29: <:
        "operator.assign",    // 30: =
        "operator.varargs",   // 31: ..
        "operator.definition", // 32: operators defined after 'def'
        "keyword.deleteDef",  // 33: destructor definition (vs call)
        "comment.tag",        // 34: doc comment tags like @note, @todo
        "comment.doc",        // 35: doc comments (/** */)
        "test.pending",       // 36: test not yet run (grey)
        "test.pass",          // 37: test passed (green)
        "test.skip",          // 38: test skipped (yellow)
        "test.fail",          // 39: test failed (red)
        "placementTarget",    // 40: target of ':=' placement (grammar: placement = ID PLACE)
        "punctuation",        // 41: , and ; (faded towards background)
        "bracket",            // 42: ( ) [ ] { } (client may leave these to VS Code)
        "number.suffix",      // 43: numeric literal type suffix (u8, i32, L, f, ...)
        "keyword.bool"        // 44: true, false (boolean literals; null stays keyword.literal)
    );

    public static final List<String> TOKEN_MODIFIERS = List.of(
        SemanticTokenModifiers.Declaration  // 0
    );

    public static final SemanticTokensLegend LEGEND = new SemanticTokensLegend(TOKEN_TYPES, TOKEN_MODIFIERS);

    // ===== Type index constants =====
    private static final int T_VARIABLE = 0;
    private static final int T_FUNCTION = 1;
    private static final int T_METHOD = 2;
    private static final int T_CLASS = 3;
    private static final int T_INTERFACE = 4;
    private static final int T_ENUM = 5;
    private static final int T_ENUM_MEMBER = 6;
    private static final int T_PARAMETER = 7;
    private static final int T_PROPERTY = 8;
    private static final int T_NAMESPACE = 9;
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
    private static final int T_KW_WITH = 20;
    private static final int T_KW_EXTERN = 21;
    private static final int T_KW_AS = 22;
    private static final int T_KW_TEST = 23;
    private static final int T_COMMENT = 24;
    private static final int T_STRING = 25;
    private static final int T_NUMBER = 26;
    private static final int T_OPERATOR = 27;
    private static final int T_OP_PLACEMENT = 28;
    private static final int T_OP_EXTENDS = 29;
    private static final int T_OP_ASSIGN = 30;
    private static final int T_OP_VARARGS = 31;
    private static final int T_OP_DEFINITION = 32;
    private static final int T_KW_DELETE_DEF = 33;
    private static final int T_COMMENT_TAG = 34;
    private static final int T_COMMENT_DOC = 35;
    public static final int T_TEST_PENDING = 36;
    public static final int T_TEST_PASS = 37;
    public static final int T_TEST_SKIP = 38;
    public static final int T_TEST_FAIL = 39;
    public static final int T_PLACEMENT_TARGET = 40;
    public static final int T_PUNCTUATION = 41;
    public static final int T_BRACKET = 42;
    public static final int T_NUMBER_SUFFIX = 43;
    private static final int T_KW_BOOL = 44;

    private static final int MOD_DECLARATION = 0;

    // ===== Keyword classification map =====
    private static final Map<String, Integer> KEYWORD_TYPES = new HashMap<>();
    static {
        for (String w : new String[]{"var", "val", "let"})
            KEYWORD_TYPES.put(w, T_KW_STORAGE);
        for (String w : new String[]{"type", "class", "interface", "enum", "property"})
            KEYWORD_TYPES.put(w, T_KW_TYPE_DECL);
        for (String w : new String[]{"public", "private", "protected", "override"})
            KEYWORD_TYPES.put(w, T_KW_VISIBILITY);
        for (String w : new String[]{"if", "else", "while", "do", "switch",
                                      "try", "catch", "finally", "throw",
                                      "return", "break", "continue"})
            KEYWORD_TYPES.put(w, T_KW_CONTROL);
        KEYWORD_TYPES.put("null", T_KW_LITERAL);
        for (String w : new String[]{"true", "false"})
            KEYWORD_TYPES.put(w, T_KW_BOOL);
        KEYWORD_TYPES.put("def", T_KW_DEF);
        KEYWORD_TYPES.put("new", T_KW_NEW);
        KEYWORD_TYPES.put("delete", T_KW_DELETE);
        KEYWORD_TYPES.put("with", T_KW_WITH);
        KEYWORD_TYPES.put("extern", T_KW_EXTERN);
        KEYWORD_TYPES.put("test", T_KW_TEST);
    }

    private static final Set<String> MEMBER_ACCESS_KEYWORDS = Set.of(
        "class", "type", "delete", "new", "interface", "enum"
    );

    private static final Set<String> ALL_KEYWORDS = KEYWORD_TYPES.keySet();

    // Keywords that introduce a declaration (variable, function, type, ...).
    // Deliberately smaller than ALL_KEYWORDS: after control keywords like
    // 'return' an identifier is a use, not a declaration.
    private static final Set<String> DECLARATION_KEYWORDS = Set.of(
        "var", "val", "let",
        "def",
        "type", "class", "interface", "enum", "property"
    );

    // ===== Patterns =====
    private static final Pattern ID_PATTERN = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*|`[^`]+`");

    private static final Pattern INTEGER_PATTERN = Pattern.compile(
        "-?(0x[0-9a-fA-F]+|[0-9](_?[0-9])*)(i[0-9]*|L|U|u[0-9]*)?"
    );

    private static final Pattern FLOAT_PATTERN = Pattern.compile(
        "-?(?:[0-9](_?[0-9])*)?\\.[0-9](_?[0-9])*(?:[eE]-?[0-9](_?[0-9])*)?(?:f[0-9]*)?" +
        "|-?[0-9](_?[0-9])*(?:\\.[0-9](_?[0-9])*)?(?:[eE]-?[0-9](_?[0-9])*)(?:f[0-9]*)?"
    );

    private static final Pattern STRING_PATTERN = Pattern.compile(
        "\"\"\".+?\"\"\"|\"([\\\\].|[^\"\\\\\\n])*\""
    );

    private static final Pattern CHAR_PATTERN = Pattern.compile(
        "'([\\\\].|[^'\\\\\\n])*'"
    );

    private static final Pattern DOC_TAG_PATTERN = Pattern.compile("@([a-zA-Z][a-zA-Z0-9]*)");

    // Trailing type suffix of a numeric literal. Hex literals may only carry
    // i/L/U/u suffixes — a trailing 'f' is a hex digit (0xff), not a float suffix.
    private static final Pattern NUMBER_SUFFIX_PATTERN = Pattern.compile("(i[0-9]*|L|U|u[0-9]*|f[0-9]*)$");
    private static final Pattern HEX_NUMBER_SUFFIX_PATTERN = Pattern.compile("(i[0-9]*|L|U|u[0-9]*)$");

    // ===== AAST Region for precise classification =====
    private static class Region {
        final int startLine, startCol, endLine, endCol; // 0-indexed, end-exclusive
        final int tokenType;
        final int modifiers;

        Region(int startLine, int startCol, int endLine, int endCol, int tokenType, int modifiers) {
            this.startLine = startLine;
            this.startCol = startCol;
            this.endLine = endLine;
            this.endCol = endCol;
            this.tokenType = tokenType;
            this.modifiers = modifiers;
        }

        boolean contains(int line, int col) {
            if (line < startLine || line > endLine) return false;
            if (line == startLine && col < startCol) return false;
            if (line == endLine && col >= endCol) return false;
            return true;
        }
    }

    private static class SemanticTokenInfo {
        final int line;
        final int startChar;
        final int length;
        final int tokenType;
        final int modifiers;

        SemanticTokenInfo(int line, int startChar, int length, int tokenType, int modifiers) {
            this.line = line;
            this.startChar = startChar;
            this.length = length;
            this.tokenType = tokenType;
            this.modifiers = modifiers;
        }
    }

    // Cache region maps per URI, invalidated when AAST file changes
    private static final Map<String, CachedRegions> regionCache = new java.util.concurrent.ConcurrentHashMap<>();

    private static class CachedRegions {
        final List<Region> regions;
        final long aastLastModified;

        CachedRegions(List<Region> regions, long aastLastModified) {
            this.regions = regions;
            this.aastLastModified = aastLastModified;
        }
    }

    public SemanticTokens computeSemanticTokens(String uri, String projectRoot, String documentText) {
        return computeSemanticTokens(uri, projectRoot, documentText, Map.of());
    }

    public SemanticTokens computeSemanticTokens(String uri, String projectRoot, String documentText,
                                                 Map<String, Integer> testStatuses) {
        List<SemanticTokenInfo> tokens = new ArrayList<>();

        if (documentText == null || documentText.isEmpty()) {
            return new SemanticTokens(List.of());
        }

        String[] lines = documentText.split("\n", -1);

        // Build AAST region map for precise classification.
        // Regions cover only the NAME position of each definition, found by
        // searching the source text from the node's begin position.
        List<Region> regions = buildRegionMap(uri, projectRoot, lines);
        System.err.println("[DEBUG] AAST regions: " + regions.size());

        tokenizeDocument(documentText, regions, tokens, lines, testStatuses);
        System.err.println("[DEBUG] Tokenized " + tokens.size() + " tokens");

        tokens.sort(Comparator.comparingInt((SemanticTokenInfo t) -> t.line)
                             .thenComparingInt(t -> t.startChar));

        return encodeTokens(tokens);
    }

    /**
     * Build a list of position regions from the AAST file.
     * Each region covers only the NAME of a definition, found by searching
     * the source text from the node's begin position.
     * Results are cached per URI and invalidated when the AAST file changes.
     */
    private List<Region> buildRegionMap(String uri, String projectRoot, String[] lines) {
        // Check cache first
        CachedRegions cached = regionCache.get(uri);
        if (cached != null) {
            // Check if AAST file has been modified since caching
            long currentModified = getAASTLastModified(projectRoot);
            if (currentModified == cached.aastLastModified) {
                return cached.regions;
            }
        }

        List<Region> regions = new ArrayList<>();
        long lastModified = 0;

        try {
            Path filePath = Paths.get(new java.net.URI(uri));
            String targetFileName = filePath.getFileName().toString();
            String targetBaseName = targetFileName.endsWith(".tyr")
                ? targetFileName.substring(0, targetFileName.length() - 4)
                : targetFileName;

            Path projectPath = Paths.get(projectRoot);
            if (!Files.exists(projectPath)) {
                return regions;
            }

            List<Path> aastFiles;
            try (var files = Files.list(projectPath)) {
                aastFiles = files
                    .filter(p -> p.toString().endsWith(".aast.sg") || p.toString().endsWith(".aast"))
                    .collect(Collectors.toList());
            }

            for (Path aastFile : aastFiles) {
                try {
                    lastModified = Math.max(lastModified, Files.getLastModifiedTime(aastFile).toMillis());
                    OGFile ogFile = OGFile.open(aastFile.toFile(), Mode.Read);
                    collectRegions(ogFile, targetFileName, targetBaseName, lines, regions);
                } catch (Exception e) {
                    System.err.println("[DEBUG] Error reading AAST file " + aastFile + ": " + e.getMessage());
                }
            }
        } catch (Exception e) {
            System.err.println("[ERROR] Error building region map for " + uri + ": " + e.getMessage());
        }

        // Cache the result
        regionCache.put(uri, new CachedRegions(regions, lastModified));
        return regions;
    }

    /**
     * Get the most recent modification time of AAST files in the project.
     */
    private long getAASTLastModified(String projectRoot) {
        try {
            Path projectPath = Paths.get(projectRoot);
            if (!Files.exists(projectPath)) return 0;
            long max = 0;
            try (var files = Files.list(projectPath)) {
                max = files
                    .filter(p -> p.toString().endsWith(".aast.sg") || p.toString().endsWith(".aast"))
                    .mapToLong(p -> {
                        try {
                            return Files.getLastModifiedTime(p).toMillis();
                        } catch (Exception e) {
                            return 0;
                        }
                    })
                    .max()
                    .orElse(0);
            }
            return max;
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * Collect narrow position regions from an OGFile, covering only the NAME
     * of each definition. The name is located by searching the source text
     * from the node's begin position.
     */
    private void collectRegions(OGFile ogFile, String targetFileName, String targetBaseName,
                                 String[] lines, List<Region> regions) {
        // Variable definitions
        ogFile.VariableDefs.stream().forEach(v -> {
            if (isFromTargetFile(v.getPos(), targetFileName, targetBaseName) && v.getName() != null) {
                addNameRegion(v.getPos(), v.getName(), T_VARIABLE, 1 << MOD_DECLARATION, lines, regions);
            }
        });

        // Functions (top-level → function, member → method)
        ogFile.Functions.stream().forEach(f -> {
            if (isFromTargetFile(f.getPos(), targetFileName, targetBaseName) && f.getName() != null) {
                int type = isInType(f.getParent()) ? T_METHOD : T_FUNCTION;
                addNameRegion(f.getPos(), f.getName(), type, 1 << MOD_DECLARATION, lines, regions);
            }
        });

        // Class definitions
        ogFile.ClassDefs.stream().forEach(c -> {
            if (isFromTargetFile(c.getPos(), targetFileName, targetBaseName) && c.getName() != null) {
                addNameRegion(c.getPos(), c.getName(), T_CLASS, 1 << MOD_DECLARATION, lines, regions);
            }
        });

        // Interface definitions
        ogFile.InterfaceDefs.stream().forEach(i -> {
            if (isFromTargetFile(i.getPos(), targetFileName, targetBaseName) && i.getName() != null) {
                addNameRegion(i.getPos(), i.getName(), T_INTERFACE, 1 << MOD_DECLARATION, lines, regions);
            }
        });

        // Enum definitions
        ogFile.EnumDefs.stream().forEach(e -> {
            if (isFromTargetFile(e.getPos(), targetFileName, targetBaseName) && e.getName() != null) {
                addNameRegion(e.getPos(), e.getName(), T_ENUM, 1 << MOD_DECLARATION, lines, regions);
            }
        });

        // Enum instances
        ogFile.EnumInstances.stream().forEach(e -> {
            if (isFromTargetFile(e.getPos(), targetFileName, targetBaseName) && e.getName() != null) {
                addNameRegion(e.getPos(), e.getName(), T_ENUM_MEMBER, 1 << MOD_DECLARATION, lines, regions);
            }
        });

        // Fields (properties)
        ogFile.Fields.stream().forEach(f -> {
            if (isFromTargetFile(f.getPos(), targetFileName, targetBaseName) && f.getName() != null) {
                addNameRegion(f.getPos(), f.getName(), T_PROPERTY, 1 << MOD_DECLARATION, lines, regions);
            }
        });

        // Formal parameters
        ogFile.FormalParameters.stream().forEach(p -> {
            if (isFromTargetFile(p.getPos(), targetFileName, targetBaseName) && p.getName() != null) {
                addNameRegion(p.getPos(), p.getName(), T_PARAMETER, 1 << MOD_DECLARATION, lines, regions);
            }
        });

        // Tests
        ogFile.Tests.stream().forEach(t -> {
            if (isFromTargetFile(t.getPos(), targetFileName, targetBaseName) && t.getName() != null) {
                addNameRegion(t.getPos(), t.getName(), T_KW_TEST, 1 << MOD_DECLARATION, lines, regions);
            }
        });
    }

    /**
     * Find the name in the source text starting from the node's begin position
     * and create a narrow region covering only the name.
     * AAST positions are 1-indexed; we convert to 0-indexed.
     */
    private void addNameRegion(tyr.tooling.sdk.ast.Position pos, String name, int tokenType,
                                int modifiers, String[] lines, List<Region> regions) {
        if (pos == null || name == null || lines == null) return;

        int startLine = (int) pos.getBeginLine() - 1;
        int startCol = (int) pos.getBeginColumn() - 1;

        if (startLine < 0 || startLine >= lines.length) return;

        String line = lines[startLine];
        if (line == null) return;

        // Search for the name starting from the node's begin column
        int searchFrom = Math.max(0, startCol);
        int nameIdx = line.indexOf(name, searchFrom);

        // If not found on the begin line, search subsequent lines (up to 5 lines)
        int foundLine = startLine;
        int foundCol = nameIdx;
        int linesSearched = 0;
        while (nameIdx < 0 && linesSearched < 5 && foundLine + 1 < lines.length) {
            foundLine++;
            linesSearched++;
            String nextLine = lines[foundLine];
            if (nextLine != null) {
                nameIdx = nextLine.indexOf(name);
                foundCol = nameIdx;
            }
        }

        if (nameIdx < 0) return; // Name not found in source

        regions.add(new Region(foundLine, foundCol, foundLine, foundCol + name.length(),
                               tokenType, modifiers));
    }

    private boolean isFromTargetFile(tyr.tooling.sdk.ast.Position pos, String targetFileName, String targetBaseName) {
        if (pos == null || pos.getFile() == null || pos.getFile().getName() == null) {
            return false;
        }
        String astFileName = new File(pos.getFile().getName()).getName();
        String astBaseName = astFileName.endsWith(".tyr")
            ? astFileName.substring(0, astFileName.length() - 4)
            : astFileName;
        return astBaseName.equals(targetBaseName) || astFileName.equals(targetFileName);
    }

    private boolean isInType(Node node) {
        Node current = node;
        while (current != null) {
            if (current instanceof TypeWithMembers) {
                return true;
            }
            current = current.getParent();
        }
        return false;
    }

    /**
     * Look up the classification for a token position from the AAST regions.
     * When multiple regions overlap, the most specific (smallest span) wins.
     * Returns null if no region matches.
     */
    private Region findRegion(List<Region> regions, int line, int col) {
        Region best = null;
        long bestSpan = Long.MAX_VALUE;
        for (Region r : regions) {
            if (r.contains(line, col)) {
                long span = (r.endLine - r.startLine) * 1000L + (r.endCol - r.startCol);
                if (span < bestSpan) {
                    bestSpan = span;
                    best = r;
                }
            }
        }
        return best;
    }

    private void tokenizeDocument(String documentText, List<Region> regions,
                                  List<SemanticTokenInfo> tokens, String[] lines,
                                  Map<String, Integer> testStatuses) {
        boolean inMultiLineComment = false;
        boolean inDocComment = false;
        boolean inTripleQuotedString = false;

        boolean prevWasDot = false;
        boolean prevWasDef = false;
        // True once a declaration (identifier/operator with declaration
        // modifier) was seen on the current line. Makes '=' a definition
        // operator (var r = ..., parameter defaults) instead of assignment.
        boolean lineHasDeclaration = false;

        for (int lineNo = 0; lineNo < lines.length; lineNo++) {
            String line = lines[lineNo];
            if (line == null || line.isEmpty()) continue;

            lineHasDeclaration = false;
            int pos = 0;
            int len = line.length();

            while (pos < len) {
                if (inTripleQuotedString) {
                    // Multi-line triple-quoted string: everything up to the
                    // closing '"""' (possibly on a later line) is string content.
                    int endIdx = line.indexOf("\"\"\"", pos);
                    if (endIdx >= 0) {
                        tokens.add(new SemanticTokenInfo(lineNo, pos, endIdx + 3 - pos, T_STRING, 0));
                        pos = endIdx + 3;
                        inTripleQuotedString = false;
                    } else {
                        tokens.add(new SemanticTokenInfo(lineNo, pos, len - pos, T_STRING, 0));
                        pos = len;
                    }
                    prevWasDot = false;
                    prevWasDef = false;
                    continue;
                }

                if (inMultiLineComment || inDocComment) {
                    int endIdx = line.indexOf("*/", pos);
                    int tokenType = inDocComment ? T_COMMENT_DOC : T_COMMENT;
                    if (endIdx >= 0) {
                        tokenizeCommentContent(line, pos, endIdx + 2, lineNo, inDocComment, tokens);
                        pos = endIdx + 2;
                        inMultiLineComment = false;
                        inDocComment = false;
                    } else {
                        tokenizeCommentContent(line, pos, len, lineNo, inDocComment, tokens);
                        pos = len;
                    }
                    continue;
                }

                if (Character.isWhitespace(line.charAt(pos))) {
                    pos++;
                    continue;
                }

                int remaining = len - pos;
                String rest = line.substring(pos);

                if (rest.startsWith("//")) {
                    tokens.add(new SemanticTokenInfo(lineNo, pos, remaining, T_COMMENT, 0));
                    break;
                }

                if (rest.startsWith("/**")) {
                    int endIdx = rest.indexOf("*/", 3);
                    if (endIdx >= 0) {
                        tokenizeCommentContent(line, pos, pos + endIdx + 2, lineNo, true, tokens);
                        pos += endIdx + 2;
                    } else {
                        tokenizeCommentContent(line, pos, len, lineNo, true, tokens);
                        inDocComment = true;
                        pos = len;
                    }
                    prevWasDot = false;
                    prevWasDef = false;
                    continue;
                }

                if (rest.startsWith("/*")) {
                    int endIdx = rest.indexOf("*/", 2);
                    if (endIdx >= 0) {
                        tokens.add(new SemanticTokenInfo(lineNo, pos, endIdx + 2, T_COMMENT, 0));
                        pos += endIdx + 2;
                    } else {
                        tokens.add(new SemanticTokenInfo(lineNo, pos, remaining, T_COMMENT, 0));
                        inMultiLineComment = true;
                        pos = len;
                    }
                    prevWasDot = false;
                    prevWasDef = false;
                    continue;
                }

                if (rest.startsWith("\"\"\"")) {
                    int endIdx = rest.indexOf("\"\"\"", 3);
                    if (endIdx >= 0) {
                        int tokenLen = endIdx + 3;
                        tokens.add(new SemanticTokenInfo(lineNo, pos, tokenLen, T_STRING, 0));
                        pos += tokenLen;
                        prevWasDot = false;
                        prevWasDef = false;
                        continue;
                    } else {
                        // The closing '"""' is on a later line.
                        tokens.add(new SemanticTokenInfo(lineNo, pos, remaining, T_STRING, 0));
                        pos = len;
                        inTripleQuotedString = true;
                        prevWasDot = false;
                        prevWasDef = false;
                        continue;
                    }
                }

                if (rest.startsWith("\"")) {
                    Matcher m = STRING_PATTERN.matcher(rest);
                    if (m.lookingAt()) {
                        int tokenLen = m.end();
                        tokens.add(new SemanticTokenInfo(lineNo, pos, tokenLen, T_STRING, 0));
                        pos += tokenLen;
                        prevWasDot = false;
                        prevWasDef = false;
                        continue;
                    }
                }

                if (rest.startsWith("'")) {
                    Matcher m = CHAR_PATTERN.matcher(rest);
                    if (m.lookingAt()) {
                        int tokenLen = m.end();
                        tokens.add(new SemanticTokenInfo(lineNo, pos, tokenLen, T_STRING, 0));
                        pos += tokenLen;
                        prevWasDot = false;
                        prevWasDef = false;
                        continue;
                    }
                }

                // After 'def', an operator definition is the whole operator
                // (maximal munch): 'def <:=' defines the three-character
                // operator '<:=' — not '<:' followed by '='. Same for
                // 'def <:<', 'def ..', 'def :=', ...
                if (prevWasDef && isOperatorChar(line.charAt(pos))) {
                    int start = pos;
                    while (pos < len && isOperatorChar(line.charAt(pos))
                            && line.charAt(pos) != ',' && line.charAt(pos) != ';') {
                        pos++;
                    }
                    tokens.add(new SemanticTokenInfo(lineNo, start, pos - start, T_OP_DEFINITION, 0));
                    prevWasDot = false;
                    prevWasDef = false;
                    continue;
                }

                // Special operators — classified by lexer token kind, not AAST regions
                if (rest.startsWith(":=")) {
                    int tokenType = prevWasDef ? T_OP_DEFINITION : T_OP_PLACEMENT;
                    int modifiers = prevWasDef ? 0 : (1 << MOD_DECLARATION);
                    tokens.add(new SemanticTokenInfo(lineNo, pos, 2, tokenType, modifiers));
                    if (modifiers != 0) lineHasDeclaration = true;
                    pos += 2;
                    prevWasDot = false;
                    prevWasDef = false;
                    continue;
                }
                if (rest.startsWith("<:=")) {
                    // '<:=' is a single three-character operator (assignability
                    // check, e.g. 'x <:= T') — not '<:' followed by '='.
                    tokens.add(new SemanticTokenInfo(lineNo, pos, 3, T_OP_EXTENDS, 0));
                    pos += 3;
                    prevWasDot = false;
                    prevWasDef = false;
                    continue;
                }
                if (rest.startsWith("<:")) {
                    int tokenType = prevWasDef ? T_OP_DEFINITION : T_OP_EXTENDS;
                    tokens.add(new SemanticTokenInfo(lineNo, pos, 2, tokenType, 0));
                    pos += 2;
                    prevWasDot = false;
                    prevWasDef = false;
                    continue;
                }
                if (rest.startsWith("..")) {
                    int tokenType = prevWasDef ? T_OP_DEFINITION : T_OP_VARARGS;
                    tokens.add(new SemanticTokenInfo(lineNo, pos, 2, tokenType, 0));
                    pos += 2;
                    prevWasDot = false;
                    prevWasDef = false;
                    continue;
                }

                // Single ':' is the 'as' keyword in Tyr
                if (rest.startsWith(":")) {
                    tokens.add(new SemanticTokenInfo(lineNo, pos, 1, T_KW_AS, 0));
                    pos += 1;
                    prevWasDot = false;
                    prevWasDef = false;
                    continue;
                }

                // Single '.' for member access
                if (rest.startsWith(".") && !rest.startsWith("..")) {
                    tokens.add(new SemanticTokenInfo(lineNo, pos, 1, T_OPERATOR, 0));
                    pos += 1;
                    prevWasDot = true;
                    prevWasDef = false;
                    continue;
                }

                // Single '=' is assignment
                if (rest.startsWith("=") && !rest.startsWith("==") && !rest.startsWith("=>")) {
                    // '=' is a definition operator in declaration context
                    // (var r = ..., parameter defaults), a plain assignment otherwise
                    int tokenType = (prevWasDef || lineHasDeclaration) ? T_OP_DEFINITION : T_OP_ASSIGN;
                    tokens.add(new SemanticTokenInfo(lineNo, pos, 1, tokenType, 0));
                    pos += 1;
                    prevWasDot = false;
                    prevWasDef = false;
                    continue;
                }

                // ID or keyword or literal
                Matcher idMatcher = ID_PATTERN.matcher(rest);
                if (idMatcher.lookingAt()) {
                    String id = idMatcher.group();
                    int tokenLen = id.length();

                    Integer keywordType = KEYWORD_TYPES.get(id);
                    if (keywordType != null) {
                        // Keywords are always classified by their lexer token kind,
                        // never overridden by AAST regions
                        int tokenType = keywordType;
                        int modifiers = 0;

                        if (prevWasDot && MEMBER_ACCESS_KEYWORDS.contains(id)) {
                            tokenType = T_KW_MEMBER;
                        } else if (id.equals("delete") && isDestructorDefinition(lines, lineNo, pos + tokenLen)) {
                            tokenType = T_KW_DELETE_DEF;
                            modifiers = 1 << MOD_DECLARATION;
                        } else if (id.equals("test") && !testStatuses.isEmpty()) {
                            // Look ahead to find the test name (string literal after 'test')
                            String testName = findTestNameAfterKeyword(lines, lineNo, pos + tokenLen);
                            if (testName != null) {
                                Integer status = testStatuses.get(testName);
                                if (status != null) {
                                    tokenType = status;
                                }
                            }
                        }

                        tokens.add(new SemanticTokenInfo(lineNo, pos, tokenLen, tokenType, modifiers));
                        if (modifiers != 0) lineHasDeclaration = true;
                        if (id.equals("def")) {
                            prevWasDef = true;
                        } else {
                            prevWasDef = false;
                        }
                    } else {
                        // Non-keyword identifier. An identifier directly followed by
                        // ':=' is a placement target (grammar: placement = ID PLACE),
                        // not a parameter — classify it before consulting AAST regions.
                        if (isFollowedByPlace(lines, lineNo, pos + tokenLen)) {
                            tokens.add(new SemanticTokenInfo(lineNo, pos, tokenLen, T_PLACEMENT_TARGET, 1 << MOD_DECLARATION));
                            lineHasDeclaration = true;
                        } else if (isPreviousTokenPlacement(line, pos) && isFollowedByAs(line, pos + tokenLen)) {
                            // Parameter definition in a placement
                            // ('target := name : Type = default'): the identifier
                            // after ':=' that introduces a type ascription is the
                            // actual definition, not a use of the placement target.
                            tokens.add(new SemanticTokenInfo(lineNo, pos, tokenLen, T_PARAMETER, 1 << MOD_DECLARATION));
                            lineHasDeclaration = true;
                        } else if (!prevWasDef && isFunctionCall(line, pos, id)) {
                            // Call target (foo(...), char(...)): function use color,
                            // never a declaration. Same identifier always looks the
                            // same regardless of surrounding context.
                            tokens.add(new SemanticTokenInfo(lineNo, pos, tokenLen, T_FUNCTION, 0));
                        } else {
                            Region region = findRegion(regions, lineNo, pos);
                            if (region != null) {
                                int mods = region.modifiers;
                                if (isDeclarationContext(line, pos)) mods |= (1 << MOD_DECLARATION);
                                tokens.add(new SemanticTokenInfo(lineNo, pos, tokenLen, region.tokenType, mods));
                                if (mods != 0) lineHasDeclaration = true;
                            } else {
                                int tokenType = prevWasDef ? T_FUNCTION : T_VARIABLE;
                                int modifiers = isDeclarationContext(line, pos) ? (1 << MOD_DECLARATION) : 0;
                                tokens.add(new SemanticTokenInfo(lineNo, pos, tokenLen, tokenType, modifiers));
                                if (modifiers != 0) lineHasDeclaration = true;
                            }
                        }
                        prevWasDot = false;
                        prevWasDef = false;
                    }
                    pos += tokenLen;
                    if (!id.equals("def")) {
                        prevWasDot = false;
                    }
                    continue;
                }

                // Numbers — take the longest of int/float match (the float
                // pattern alone would cut hex literals like 0x1fu8 down to '0'),
                // then split off a trailing type suffix (u8, i32, L, f, ...)
                // as its own token so the client can fade it towards background.
                Matcher intMatcher = INTEGER_PATTERN.matcher(rest);
                Matcher floatMatcher = FLOAT_PATTERN.matcher(rest);
                int intLen = intMatcher.lookingAt() ? intMatcher.end() : 0;
                int floatLen = floatMatcher.lookingAt() ? floatMatcher.end() : 0;
                int tokenLen = Math.max(intLen, floatLen);
                if (tokenLen > 0) {
                    addNumberTokens(rest.substring(0, tokenLen), lineNo, pos, tokens);
                    pos += tokenLen;
                    prevWasDot = false;
                    prevWasDef = false;
                    continue;
                }

                // Brackets get their own token type so no character is left
                // uncolored; the client decides whether to paint them
                // (neutral grey in 'ThyDE dark') or leave them to VS Code's
                // bracket pair rainbow coloring (debug and other themes).
                if (isBracket(line.charAt(pos))) {
                    tokens.add(new SemanticTokenInfo(lineNo, pos, 1, T_BRACKET, 0));
                    pos++;
                    prevWasDot = false;
                    prevWasDef = false;
                    continue;
                }

                // General operators
                if (isOperatorChar(line.charAt(pos))) {
                    char c = line.charAt(pos);
                    if (c == ',' || c == ';') {
                        // Punctuation gets its own token type so the client can
                        // fade it towards the background; it also breaks up
                        // operator groups (e.g. "++;" -> "++" + ";")
                        tokens.add(new SemanticTokenInfo(lineNo, pos, 1, T_PUNCTUATION, 0));
                        pos++;
                        prevWasDot = false;
                        prevWasDef = false;
                        continue;
                    }
                    int start = pos;
                    while (pos < len && isOperatorChar(line.charAt(pos))
                            && line.charAt(pos) != ',' && line.charAt(pos) != ';') {
                        pos++;
                    }
                    int tokenType = prevWasDef ? T_OP_DEFINITION : T_OPERATOR;
                    int modifiers = prevWasDef ? 0 : (isDeclarationContext(line, start) ? (1 << MOD_DECLARATION) : 0);
                    tokens.add(new SemanticTokenInfo(lineNo, start, pos - start, tokenType, modifiers));
                    if (modifiers != 0) lineHasDeclaration = true;
                    prevWasDot = false;
                    prevWasDef = false;
                    continue;
                }

                pos++;
            }
        }
    }

    /**
     * Tokenize comment content, extracting @tag patterns from doc comments.
     * Doc comments use T_COMMENT_DOC as the base type; tags use T_COMMENT_TAG.
     */
    private void tokenizeCommentContent(String line, int start, int end, int lineNo,
                                         boolean isDocComment, List<SemanticTokenInfo> tokens) {
        String content = line.substring(start, end);
        int baseType = isDocComment ? T_COMMENT_DOC : T_COMMENT;

        if (isDocComment) {
            Matcher m = DOC_TAG_PATTERN.matcher(content);
            int lastEnd = 0;
            while (m.find()) {
                if (m.start() > lastEnd) {
                    tokens.add(new SemanticTokenInfo(lineNo, start + lastEnd, m.start() - lastEnd, baseType, 0));
                }
                tokens.add(new SemanticTokenInfo(lineNo, start + m.start(), m.end() - m.start(), T_COMMENT_TAG, 0));
                lastEnd = m.end();
            }
            if (lastEnd < content.length()) {
                tokens.add(new SemanticTokenInfo(lineNo, start + lastEnd, content.length() - lastEnd, baseType, 0));
            }
        } else {
            tokens.add(new SemanticTokenInfo(lineNo, start, end - start, baseType, 0));
        }
    }

    /**
     * Look ahead from the given position to find a test name string literal.
     * After 'test' keyword, the test name is a string literal like "my test".
     * Returns the name without quotes, or null if not found.
     */
    private String findTestNameAfterKeyword(String[] lines, int lineNo, int startPos) {
        if (lines == null || lineNo >= lines.length) return null;

        String line = lines[lineNo];
        if (line == null) return null;

        int pos = startPos;
        // Skip whitespace
        while (pos < line.length() && Character.isWhitespace(line.charAt(pos))) {
            pos++;
        }

        // Expect a string literal
        if (pos < line.length() && line.charAt(pos) == '"') {
            int endQuote = line.indexOf('"', pos + 1);
            if (endQuote > pos + 1) {
                return line.substring(pos + 1, endQuote);
            }
        }

        // Also check next line (test name might be on the next line)
        if (lineNo + 1 < lines.length) {
            String nextLine = lines[lineNo + 1];
            if (nextLine != null) {
                int p = 0;
                while (p < nextLine.length() && Character.isWhitespace(nextLine.charAt(p))) {
                    p++;
                }
                if (p < nextLine.length() && nextLine.charAt(p) == '"') {
                    int endQuote = nextLine.indexOf('"', p + 1);
                    if (endQuote > p + 1) {
                        return nextLine.substring(p + 1, endQuote);
                    }
                }
            }
        }

        return null;
    }

    /**
     * Check whether the identifier at pos is a call target: directly followed
     * by '(' (whitespace allowed), and not preceded by 'new'/'delete' (those
     * construct types, they are not calls).
     */
    private boolean isFunctionCall(String line, int pos, String id) {
        int idx = pos + id.length();
        while (idx < line.length() && Character.isWhitespace(line.charAt(idx))) {
            idx++;
        }
        if (idx >= line.length() || line.charAt(idx) != '(') return false;
        String before = line.substring(0, pos).trim();
        if (before.isEmpty()) return true;
        String lastWord = before.substring(before.lastIndexOf(' ') + 1);
        return !lastWord.equals("new") && !lastWord.equals("delete");
    }

    /**
     * Check whether the identifier ending at startPos is immediately followed
     * by the placement operator ':=' (grammar: placement = ID PLACE).
     * Whitespace and a line break between identifier and ':=' are allowed.
     */
    private boolean isFollowedByPlace(String[] lines, int lineNo, int startPos) {
        String line = lines[lineNo];
        int idx = startPos;
        while (idx < line.length() && Character.isWhitespace(line.charAt(idx))) {
            idx++;
        }
        if (line.startsWith(":=", idx)) return true;
        if (idx >= line.length() && lineNo + 1 < lines.length) {
            String nextLine = lines[lineNo + 1];
            if (nextLine != null) {
                int p = 0;
                while (p < nextLine.length() && Character.isWhitespace(nextLine.charAt(p))) {
                    p++;
                }
                return nextLine.startsWith(":=", p);
            }
        }
        return false;
    }

    /**
     * Check whether the token immediately before pos (skipping whitespace) is
     * the placement operator ':='. Used to recognize parameter definitions in
     * placements of the form 'target := name : Type = default'.
     */
    private boolean isPreviousTokenPlacement(String line, int pos) {
        int idx = pos - 1;
        while (idx >= 0 && Character.isWhitespace(line.charAt(idx))) {
            idx--;
        }
        return idx >= 1 && line.charAt(idx) == '=' && line.charAt(idx - 1) == ':';
    }

    /**
     * Check whether the identifier ending at startPos is followed by a single
     * ':' (the 'as' type ascription), e.g. 'msg : String'. ':=' does not count.
     */
    private boolean isFollowedByAs(String line, int startPos) {
        int idx = startPos;
        while (idx < line.length() && Character.isWhitespace(line.charAt(idx))) {
            idx++;
        }
        return idx < line.length() && line.charAt(idx) == ':'
            && !line.startsWith(":=", idx);
    }

    /**
     * Check whether 'delete' starts a destructor definition
     * (delete { ... }, delete;, delete <: T { ... }) rather than a
     * destructor call (delete msg). Looks ahead on the same line and,
     * if the line ends right after 'delete', on the next line.
     */
    private boolean isDestructorDefinition(String[] lines, int lineNo, int startPos) {
        String line = lines[lineNo];
        int idx = startPos;
        while (idx < line.length() && Character.isWhitespace(line.charAt(idx))) {
            idx++;
        }
        if (idx < line.length()) {
            char c = line.charAt(idx);
            if (c == '{' || c == ';') return true;
            if (line.startsWith("<:", idx)) {
                // Type extension: a definition if the line contains a body or terminator
                return line.indexOf('{', idx) >= 0 || line.indexOf(';', idx) >= 0;
            }
            return false; // e.g. 'delete msg' is a call
        }
        // 'delete' at end of line — check the next line for '{' or ';'
        if (lineNo + 1 < lines.length) {
            String nextLine = lines[lineNo + 1];
            if (nextLine != null) {
                int p = 0;
                while (p < nextLine.length() && Character.isWhitespace(nextLine.charAt(p))) {
                    p++;
                }
                if (p < nextLine.length()) {
                    char c = nextLine.charAt(p);
                    if (c == '{' || c == ';') return true;
                    if (nextLine.startsWith("<:", p)) {
                        return nextLine.indexOf('{', p) >= 0 || nextLine.indexOf(';', p) >= 0;
                    }
                }
            }
        }
        return false;
    }

    private boolean isDeclarationContext(String line, int pos) {
        String before = line.substring(0, pos).trim();
        if (before.isEmpty()) return false;
        String lastWord = before.substring(before.lastIndexOf(' ') + 1);
        return DECLARATION_KEYWORDS.contains(lastWord);
    }

    /**
     * Emit a numeric literal, splitting off a trailing type suffix
     * (u8, i32, L, U, f, f32, ...) into its own token so the client can
     * fade the suffix and keep the digits readable.
     */
    private void addNumberTokens(String text, int lineNo, int pos, List<SemanticTokenInfo> tokens) {
        boolean hex = text.startsWith("0x");
        Matcher m = (hex ? HEX_NUMBER_SUFFIX_PATTERN : NUMBER_SUFFIX_PATTERN).matcher(text);
        if (m.find() && m.start() > 0) {
            tokens.add(new SemanticTokenInfo(lineNo, pos, m.start(), T_NUMBER, 0));
            tokens.add(new SemanticTokenInfo(lineNo, pos + m.start(), text.length() - m.start(), T_NUMBER_SUFFIX, 0));
        } else {
            tokens.add(new SemanticTokenInfo(lineNo, pos, text.length(), T_NUMBER, 0));
        }
    }

    private boolean isBracket(char c) {
        return "()[]{}".indexOf(c) >= 0;
    }

    private boolean isOperatorChar(char c) {
        // Brackets () [] {} are handled separately (T_BRACKET), not as operators.
        return "!#$%&*+-/:<=>?@\\^|~.,;".indexOf(c) >= 0;
    }

    private SemanticTokens encodeTokens(List<SemanticTokenInfo> tokens) {
        List<Integer> data = new ArrayList<>();

        int prevLine = 0;
        int prevStartChar = 0;

        for (SemanticTokenInfo token : tokens) {
            int deltaLine = token.line - prevLine;
            int deltaStartChar;
            if (deltaLine == 0) {
                deltaStartChar = token.startChar - prevStartChar;
            } else {
                deltaStartChar = token.startChar;
            }

            data.add(deltaLine);
            data.add(deltaStartChar);
            data.add(token.length);
            data.add(token.tokenType);
            data.add(token.modifiers);

            prevLine = token.line;
            prevStartChar = token.startChar;
        }

        return new SemanticTokens(data);
    }
}
