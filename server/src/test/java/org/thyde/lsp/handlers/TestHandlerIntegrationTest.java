package org.thyde.lsp.handlers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.thyde.lsp.TestResultParser;
import org.thyde.lsp.TestResultParser.TestCase;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for TestResultParser XML parsing with file system operations.
 * TestHandler's test extraction is now SDK-based and covered by AASTReaderTest.
 */
public class TestHandlerIntegrationTest {

    @TempDir
    Path tempDir;

    /**
     * Test that simulates parsing XML output from a test run
     */
    @Test
    public void testParseXmlOutput() throws IOException {
        String xmlContent = """
            <?xml version="1.0" encoding="UTF-8" ?>
            <testsuite errors="0" failures="0" hostname="testhost" name="test-project.1" skipped="0" tests="2" time="0.002">
                <testcase classname="test-project.TestClass" name="testMethod1" time="0.001">
                    <system-out><![CDATA[]]></system-out>
                </testcase>
                <testcase classname="test-project.TestClass" name="testMethod2" time="0.001">
                    <system-out><![CDATA[]]></system-out>
                </testcase>
            </testsuite>
            """;

        List<TestCase> testCases = TestResultParser.parseTestResults(xmlContent, tempDir.toString());

        assertNotNull(testCases);
        assertEquals(2, testCases.size());

        TestCase testCase1 = testCases.get(0);
        assertEquals("test-project.TestClass", testCase1.className);
        assertEquals("testMethod1", testCase1.name);
        assertTrue(testCase1.success);
        assertEquals("test-project.TestClass.testMethod1", testCase1.getFullName());

        TestCase testCase2 = testCases.get(1);
        assertEquals("test-project.TestClass", testCase2.className);
        assertEquals("testMethod2", testCase2.name);
        assertTrue(testCase2.success);
    }

    /**
     * Test that XML files can be read from a directory and parsed
     */
    @Test
    public void testReadAndParseXmlFilesFromDirectory() throws IOException {
        Path xmlDir = tempDir.resolve("xml-dir");
        Files.createDirectories(xmlDir);

        String xml1 = """
            <?xml version="1.0" encoding="UTF-8" ?>
            <testsuite name="suite1" tests="1">
                <testcase classname="TestClass1" name="test1" time="0.001" />
            </testsuite>
            """;
        Files.writeString(xmlDir.resolve("TEST-suite1.xml"), xml1);

        String xml2 = """
            <?xml version="1.0" encoding="UTF-8" ?>
            <testsuite name="suite2" tests="1">
                <testcase classname="TestClass2" name="test2" time="0.001" />
            </testsuite>
            """;
        Files.writeString(xmlDir.resolve("TEST-suite2.xml"), xml2);

        List<String> xmlContents = new java.util.ArrayList<>();
        try (var files = Files.list(xmlDir)) {
            files.filter(p -> p.toString().endsWith(".xml"))
                .forEach(p -> {
                    try {
                        xmlContents.add(Files.readString(p));
                    } catch (IOException e) {
                        fail("Failed to read XML file: " + p);
                    }
                });
        }

        assertEquals(2, xmlContents.size());

        List<TestCase> allTestCases = new java.util.ArrayList<>();
        for (String xmlContent : xmlContents) {
            allTestCases.addAll(TestResultParser.parseTestResults(xmlContent, "/tmp/test"));
        }

        assertEquals(2, allTestCases.size());

        boolean foundTest1 = false;
        boolean foundTest2 = false;
        for (TestCase tc : allTestCases) {
            if (tc.className.equals("TestClass1") && tc.name.equals("test1")) {
                foundTest1 = true;
            }
            if (tc.className.equals("TestClass2") && tc.name.equals("test2")) {
                foundTest2 = true;
            }
        }
        assertTrue(foundTest1, "TestClass1.test1 should be found");
        assertTrue(foundTest2, "TestClass2.test2 should be found");
    }

    /**
     * Test parsing XML with the conformance-test project naming convention
     */
    @Test
    public void testParseConformanceTestXml() {
        String xmlContent = """
            <?xml version="1.0" encoding="UTF-8" ?>
            <testsuite errors="0" failures="0" hostname="testhost" name="conformance-test.1" skipped="0" tests="1" time="0.001">
                <testcase classname="conformance-test.T" name="use" time="0.001">
                    <system-out><![CDATA[]]></system-out>
                </testcase>
            </testsuite>
            """;

        List<TestCase> testCases = TestResultParser.parseTestResults(xmlContent, tempDir.toString());

        assertNotNull(testCases);
        assertEquals(1, testCases.size());
        assertEquals("conformance-test.T", testCases.get(0).className);
        assertEquals("use", testCases.get(0).name);
        assertTrue(testCases.get(0).success);
        assertEquals("conformance-test.T.use", testCases.get(0).getFullName());
    }
}
