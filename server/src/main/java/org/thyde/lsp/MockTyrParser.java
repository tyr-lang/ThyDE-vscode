package org.thyde.lsp;

import java.util.*;

public class MockTyrParser {
    private static final Map<String, String> documentCache = new HashMap<>();
    private static final Set<String> TYR_KEYWORDS = Set.of(
        "let", "fun", "if", "then", "else", "match", "with", "type", "data", "case", "of"
    );

    public static void cacheDocument(String uri, String text) {
        documentCache.put(uri, text);
    }

    public static String getDocumentContent(String uri) {
        return documentCache.getOrDefault(uri, "");
    }

    public static List<String> getCompletionSuggestions(String text, int line, int character) {
        List<String> suggestions = new ArrayList<>();
        suggestions.addAll(TYR_KEYWORDS);

        // Extrahiere Variablen/Funktionen aus dem Text
        String[] lines = text.split("\n");
        for (String lineText : lines) {
            if (lineText.trim().startsWith("let ")) {
                String varName = lineText.trim().substring(4).split("=")[0].trim();
                suggestions.add(varName);
            } else if (lineText.trim().startsWith("fun ")) {
                String funcName = lineText.trim().substring(4).split("\\(")[0].trim();
                suggestions.add(funcName);
            }
        }
        return suggestions;
    }

    public static String getHoverInfo(String word) {
        return switch (word) {
            case "let" -> "Variablendefinition: `let x = <expr>`";
            case "fun" -> "Funktionsdefinition: `fun f(x) = <expr>`";
            case "if" -> "Bedingte Anweisung: `if <cond> then <expr> else <expr>`";
            case "match" -> "Pattern Matching: `match <expr> with | <pattern> -> <expr>`";
            case "type" -> "Typdefinition: `type T = <type>`";
            case "data" -> "Algebraischer Datentyp: `data T = A | B`";
            default -> null;
        };
    }
}
