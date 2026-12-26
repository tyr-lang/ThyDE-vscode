package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.MarkupContent;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Retains test execution output per test and provides hover information
 * for test tokens. Output of every test (passed, failed, skipped) is kept.
 *
 * The output is parsed from the non-silent {@code tyr test} console output,
 * which contains one section per test:
 * <pre>
 * [>- start &lt;className&gt; test &lt;testName&gt; -&lt;]
 * ...test output...
 * === end test: success ===
 * </pre>
 *
 * Formatting happens already when the output is cached, so the cached
 * representation uses constant memory: at most {@link #MAX_OUTPUT_LINES}
 * lines. Each line is formatted as {@code nr|content} with the original
 * line number, zero-padded to a fixed width derived from the total line
 * count. If lines were dropped, the formatted output starts with a
 * {@code [...]} truncation marker. A trailing newline in the output is a
 * blank line, i.e. {@code "hello"} is one line and {@code "hello\n"} is
 * two lines.
 */
public class TestHoverHandler {

    /** Maximum number of output lines retained per test. */
    public static final int MAX_OUTPUT_LINES = 100;

    private static final Pattern START_PATTERN = Pattern.compile("^\\[>- start (.+?) -<\\]\\s*$");
    private static final Pattern END_PATTERN = Pattern.compile("^=== end test: (\\w+) ===\\s*$");
    private static final String TRUNCATION_MARKER = "[...]";

    /** A test declaration region in a document. */
    public static class TestRegion {
        public final Range range;
        public final String fullName;
        public final String testName;

        public TestRegion(Range range, String fullName, String testName) {
            this.range = range;
            this.fullName = fullName;
            this.testName = testName;
        }
    }

    private final Map<String, List<TestRegion>> regions = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> outputs = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Integer>> statuses = new ConcurrentHashMap<>();

    public void update(String uri, List<TestRegion> testRegions,
                       Map<String, String> testOutputs, Map<String, Integer> statusMap) {
        regions.put(uri, testRegions);
        outputs.put(uri, testOutputs);
        statuses.put(uri, statusMap);
    }

    public void remove(String uri) {
        regions.remove(uri);
        outputs.remove(uri);
        statuses.remove(uri);
    }

    /**
     * Returns hover information if the position lies within a test region
     * that has retained execution data, otherwise {@code null}.
     */
    public Hover hover(String uri, Position position) {
        List<TestRegion> testRegions = regions.get(uri);
        if (testRegions == null) {
            return null;
        }
        for (TestRegion region : testRegions) {
            if (contains(region.range, position)) {
                return buildHover(uri, region);
            }
        }
        return null;
    }

    /**
     * Parses the non-silent {@code tyr test} output into per-test output.
     * The result contains entries keyed by short test name and by
     * {@code className.testName}. Values are already formatted for display:
     * bounded in lines, numbered as {@code nr|content}, and prefixed with
     * a {@code [...]} marker if lines were dropped.
     */
    public static Map<String, String> parseTestOutput(String rawOutput) {
        Map<String, String> result = new HashMap<>();
        if (rawOutput == null || rawOutput.isEmpty()) {
            return result;
        }

        String currentKey = null;
        String currentShortName = null;
        List<String> currentLines = new java.util.ArrayList<>();

        for (String line : rawOutput.split("\n", -1)) {
            Matcher start = START_PATTERN.matcher(line);
            if (start.matches()) {
                currentKey = null;
                currentShortName = null;
                currentLines.clear();
                String inner = start.group(1);
                int separator = inner.lastIndexOf(" test ");
                if (separator >= 0) {
                    String className = inner.substring(0, separator);
                    currentShortName = inner.substring(separator + " test ".length());
                    currentKey = className + "." + currentShortName;
                } else {
                    currentShortName = inner;
                    currentKey = inner;
                }
                continue;
            }

            Matcher end = END_PATTERN.matcher(line);
            if (end.matches() && currentKey != null) {
                String text = formatOutput(currentLines);
                result.put(currentShortName, text);
                result.put(currentKey, text);
                currentKey = null;
                currentShortName = null;
                currentLines.clear();
                continue;
            }

            if (currentKey != null) {
                currentLines.add(line);
            }
        }
        return result;
    }

    /**
     * Formats the lines of one test section for caching and display.
     * Returns an empty string if the section contains no content at all.
     */
    private static String formatOutput(List<String> lines) {
        boolean hasContent = lines.stream().anyMatch(line -> !line.isBlank());
        if (!hasContent) {
            return "";
        }

        int total = lines.size();
        int width = String.valueOf(total).length();
        int from = Math.max(0, total - MAX_OUTPUT_LINES);

        StringBuilder formatted = new StringBuilder();
        if (from > 0) {
            formatted.append(TRUNCATION_MARKER).append('\n');
        }
        for (int i = from; i < total; i++) {
            formatted.append(String.format("%0" + width + "d|%s", i + 1, lines.get(i)));
            if (i < total - 1) {
                formatted.append('\n');
            }
        }
        return formatted.toString();
    }

    private Hover buildHover(String uri, TestRegion region) {
        StringBuilder markdown = new StringBuilder();
        markdown.append("**Test: ").append(region.testName).append("** — ")
            .append(statusLabel(uri, region));

        String output = findOutput(uri, region);
        if (output != null && !output.isEmpty()) {
            markdown.append("\n\n```text\n").append(output).append("\n```");
        }

        MarkupContent content = new MarkupContent();
        content.setKind("markdown");
        content.setValue(markdown.toString());

        Hover hover = new Hover();
        hover.setContents(content);
        hover.setRange(region.range);
        return hover;
    }

    private String statusLabel(String uri, TestRegion region) {
        Map<String, Integer> statusMap = statuses.getOrDefault(uri, Map.of());
        Integer status = statusMap.get(region.testName);
        if (status == null) {
            status = statusMap.get(region.fullName);
        }
        if (status == null) {
            return "Not run";
        }
        if (status == SemanticTokensHandler.T_TEST_PASS) {
            return "Passed";
        }
        if (status == SemanticTokensHandler.T_TEST_FAIL) {
            return "Failed";
        }
        if (status == SemanticTokensHandler.T_TEST_SKIP) {
            return "Skipped";
        }
        if (status == SemanticTokensHandler.T_TEST_COMPILED) {
            return "Compiled";
        }
        return "Not run";
    }

    private String findOutput(String uri, TestRegion region) {
        Map<String, String> outputMap = outputs.getOrDefault(uri, Map.of());
        String output = outputMap.get(region.testName);
        if (output == null) {
            output = outputMap.get(region.fullName);
        }
        return output;
    }

    private static boolean contains(Range range, Position position) {
        return compare(position, range.getStart()) >= 0 && compare(position, range.getEnd()) <= 0;
    }

    private static int compare(Position a, Position b) {
        if (a.getLine() != b.getLine()) {
            return Integer.compare(a.getLine(), b.getLine());
        }
        return Integer.compare(a.getCharacter(), b.getCharacter());
    }
}
