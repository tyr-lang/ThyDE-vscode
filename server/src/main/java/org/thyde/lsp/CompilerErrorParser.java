package org.thyde.lsp;

import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses compiler error output of the Tyr tooling into LSP diagnostics.
 *
 * Current tyr output format:
 * <pre>
 * [error] @ &lt;file&gt; at &lt;line&gt;:&lt;col&gt;
 * [error] &lt;message line 1&gt;
 * [error] &lt;message line 2&gt;
 * </pre>
 *
 * The legacy location format
 * {@code [error] @ <file> from <line>:<col> until <line>:<col>} is accepted
 * as well. Line and column numbers are 1-indexed in the output.
 */
public class CompilerErrorParser {

    private static final Pattern AT_PATTERN = Pattern.compile(
        "^\\[error\\]\\s+@\\s+(?<file>.+?)\\s+at\\s+(?<line>\\d+):(?<col>\\d+)\\s*$");
    private static final Pattern RANGE_PATTERN = Pattern.compile(
        "^\\[error\\]\\s+@\\s+(?<file>.+?)\\s+from\\s+(?<startLine>\\d+):(?<startCol>\\d+)" +
        "\\s+until\\s+(?<endLine>\\d+):(?<endCol>\\d+)\\s*$");

    /**
     * Parses compiler errors from {@code output}. If {@code targetFileName} is
     * non-null, only errors whose file name ends with it are returned.
     */
    public static List<Diagnostic> parse(String output, String targetFileName) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        if (output == null || output.isEmpty()) {
            return diagnostics;
        }

        String[] lines = output.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            Matcher at = AT_PATTERN.matcher(lines[i]);
            Matcher range = RANGE_PATTERN.matcher(lines[i]);
            if (!at.matches() && !range.matches()) {
                continue;
            }

            String file = at.matches() ? at.group("file") : range.group("file");
            int startLine;
            int startCol;
            int endLine;
            int endCol;
            if (at.matches()) {
                startLine = Integer.parseInt(at.group("line")) - 1;
                startCol = Integer.parseInt(at.group("col")) - 1;
                endLine = startLine;
                endCol = startCol + 1;
            } else {
                startLine = Integer.parseInt(range.group("startLine")) - 1;
                startCol = Integer.parseInt(range.group("startCol")) - 1;
                endLine = Integer.parseInt(range.group("endLine")) - 1;
                endCol = Integer.parseInt(range.group("endCol")) - 1;
            }

            StringBuilder message = new StringBuilder();
            int j = i + 1;
            while (j < lines.length && lines[j].startsWith("[error]") && !isLocation(lines[j])) {
                String content = lines[j].substring("[error]".length());
                if (content.startsWith(" ")) {
                    content = content.substring(1);
                }
                if (message.length() > 0) {
                    message.append('\n');
                }
                message.append(content);
                j++;
            }
            if (message.length() == 0) {
                message.append("Compilation error");
            }

            if (targetFileName == null || file.endsWith(targetFileName)) {
                Diagnostic diagnostic = new Diagnostic();
                diagnostic.setRange(new Range(
                    new Position(Math.max(0, startLine), Math.max(0, startCol)),
                    new Position(Math.max(0, endLine), Math.max(0, endCol))));
                diagnostic.setMessage(message.toString());
                diagnostic.setSeverity(DiagnosticSeverity.Error);
                diagnostic.setSource("Tyr Compiler");
                diagnostics.add(diagnostic);
            }
            i = j - 1;
        }
        return diagnostics;
    }

    private static boolean isLocation(String line) {
        return AT_PATTERN.matcher(line).matches() || RANGE_PATTERN.matcher(line).matches();
    }
}
