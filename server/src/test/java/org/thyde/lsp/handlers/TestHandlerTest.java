package org.thyde.lsp.handlers;

import org.junit.jupiter.api.Test;
import org.thyde.lsp.TestResultParser;
import org.thyde.lsp.TestResultParser.TestCase;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for TestResultParser XML parsing.
 * TestHandler's test extraction is now SDK-based and covered by AASTReaderTest.
 */
public class TestHandlerTest {

    /**
     * Test that TestResultParser can parse valid JUnit XML
     */
    @Test
    public void testParseValidTestResults() {
        String xmlContent = """
            <?xml version="1.0" encoding="UTF-8" ?>
            <testsuite errors="0" failures="0" hostname="testhost" name="test.1" skipped="0" tests="2" time="0.001">
                <testcase classname="test.TestClass" name="testMethod1" time="0.001">
                    <system-out><![CDATA[]]></system-out>
                </testcase>
                <testcase classname="test.TestClass" name="testMethod2" time="0.001">
                    <system-out><![CDATA[]]></system-out>
                </testcase>
            </testsuite>
            """;

        List<TestCase> testCases = TestResultParser.parseTestResults(xmlContent, "/tmp/test");

        assertNotNull(testCases);
        assertEquals(2, testCases.size());

        TestCase testCase1 = testCases.get(0);
        assertEquals("test.TestClass", testCase1.className);
        assertEquals("testMethod1", testCase1.name);
        assertTrue(testCase1.success);
        assertNull(testCase1.errorMessage);
        assertNull(testCase1.failureMessage);

        TestCase testCase2 = testCases.get(1);
        assertEquals("test.TestClass", testCase2.className);
        assertEquals("testMethod2", testCase2.name);
        assertTrue(testCase2.success);
    }

    /**
     * Test that TestResultParser can parse test failures
     */
    @Test
    public void testParseTestFailure() {
        String xmlContent = """
            <?xml version="1.0" encoding="UTF-8" ?>
            <testsuite errors="1" failures="0" hostname="testhost" name="test.1" skipped="0" tests="1" time="0.001">
                <testcase classname="test.TestClass" name="testMethod" time="0.001">
                    <error message="Test failed with error" type="assertion" />
                    <system-err><![CDATA[Error message here]]></system-err>
                </testcase>
            </testsuite>
            """;

        List<TestCase> testCases = TestResultParser.parseTestResults(xmlContent, "/tmp/test");

        assertNotNull(testCases);
        assertEquals(1, testCases.size());

        TestCase testCase = testCases.get(0);
        assertEquals("test.TestClass", testCase.className);
        assertEquals("testMethod", testCase.name);
        assertFalse(testCase.success);
        assertNotNull(testCase.errorMessage);
        assertEquals("Test failed with error", testCase.errorMessage);
        assertEquals("assertion", testCase.errorType);
    }

    /**
     * Test that TestResultParser can parse test with failure message
     */
    @Test
    public void testParseTestWithFailureMessage() {
        String xmlContent = """
            <?xml version="1.0" encoding="UTF-8" ?>
            <testsuite errors="0" failures="1" hostname="testhost" name="test.1" skipped="0" tests="1" time="0.001">
                <testcase classname="test.TestClass" name="testMethod" time="0.001">
                    <failure message="Assertion failed" type="assertion" />
                </testcase>
            </testsuite>
            """;

        List<TestCase> testCases = TestResultParser.parseTestResults(xmlContent, "/tmp/test");

        assertNotNull(testCases);
        assertEquals(1, testCases.size());

        TestCase testCase = testCases.get(0);
        assertFalse(testCase.success);
        assertNotNull(testCase.failureMessage);
        assertEquals("Assertion failed", testCase.failureMessage);
    }

    /**
     * Test that TestResultParser can parse skipped tests
     */
    @Test
    public void testParseSkippedTest() {
        String xmlContent = """
            <?xml version="1.0" encoding="UTF-8" ?>
            <testsuite errors="0" failures="0" hostname="testhost" name="test.1" skipped="1" tests="1" time="0.001">
                <testcase classname="test.TestClass" name="testMethod" time="0.001">
                    <skipped />
                </testcase>
            </testsuite>
            """;

        List<TestCase> testCases = TestResultParser.parseTestResults(xmlContent, "/tmp/test");

        assertNotNull(testCases);
        assertEquals(1, testCases.size());

        TestCase testCase = testCases.get(0);
        assertTrue(testCase.skipped);
        assertTrue(testCase.success); // Skipped tests are considered successful
    }

    /**
     * Test that XML files can be read from test resources
     */
    @Test
    public void testReadXmlFilesFromResources() throws IOException {
        Path xmlPath = Path.of("src/test/resources/test-projects/test-xml-output/TEST-test-project-1.xml");

        assertTrue(Files.exists(xmlPath), "Test XML file should exist");

        String xmlContent = Files.readString(xmlPath);
        assertNotNull(xmlContent);
        assertTrue(xmlContent.contains("<testsuite"));
        assertTrue(xmlContent.contains("test_project.TestClass"));

        List<TestCase> testCases = TestResultParser.parseTestResults(xmlContent, "/tmp/test");
        assertNotNull(testCases);
        assertEquals(2, testCases.size());
    }

    @Test
    public void testMarkTestsSetsStatusForDeclaredTests() {
        TestHandler handler = new TestHandler();
        String uri = "file:///tmp/project/src/sample.tyr";
        handler.cacheDocument(uri, """
            test "named test" {
                assert true
            }
            test simpleTest {
                assert true
            }
            """);

        handler.markTests(uri, SemanticTokensHandler.T_TEST_PENDING);

        Map<String, Integer> statuses = handler.getTestStatuses(uri);
        assertEquals(SemanticTokensHandler.T_TEST_PENDING, statuses.get("named test"));
        assertEquals(SemanticTokensHandler.T_TEST_PENDING, statuses.get("simpleTest"));
    }

    @Test
    public void testMarkTestsLifecyclePendingThenCompiled() {
        TestHandler handler = new TestHandler();
        String uri = "file:///tmp/project/src/sample.tyr";
        handler.cacheDocument(uri, "test sampleTest {\n    assert true\n}\n");

        handler.markTests(uri, SemanticTokensHandler.T_TEST_PENDING);
        assertEquals(SemanticTokensHandler.T_TEST_PENDING,
            handler.getTestStatuses(uri).get("sampleTest"));

        handler.markTests(uri, SemanticTokensHandler.T_TEST_COMPILED);
        assertEquals(SemanticTokensHandler.T_TEST_COMPILED,
            handler.getTestStatuses(uri).get("sampleTest"));
    }

    @Test
    public void testMarkTestsUnknownDocumentIsIgnored() {
        TestHandler handler = new TestHandler();
        handler.markTests("file:///tmp/not-cached.tyr", SemanticTokensHandler.T_TEST_PENDING);
        assertTrue(handler.getTestStatuses("file:///tmp/not-cached.tyr").isEmpty());
    }
}
