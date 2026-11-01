package org.thyde.lsp.handlers;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.thyde.lsp.TestResultParser;
import org.thyde.lsp.TestResultParser.TestCase;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for TestHandler to ensure XML output handling works correctly
 */
public class TestHandlerTest {
    
    private TestHandler testHandler;
    
    @BeforeEach
    public void setUp() {
        testHandler = new TestHandler();
    }
    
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
        
        // Parse the XML
        List<TestCase> testCases = TestResultParser.parseTestResults(xmlContent, "/tmp/test");
        assertNotNull(testCases);
        assertEquals(2, testCases.size());
    }
    
    /**
     * Test extractClassNameFromUri with various file paths
     */
    @Test
    public void testExtractClassNameFromUri() {
        // Test with simple file name
        String uri1 = "file:///tmp/test.tyr";
        String className1 = testHandler.extractClassNameFromUri(uri1);
        assertEquals("test", className1);
        
        // Test with path containing src
        String uri2 = "file:///tmp/project/src/main/Test.tyr";
        String className2 = testHandler.extractClassNameFromUri(uri2);
        // Should extract relative path from project root (assuming package.draupnir is in /tmp/project)
        // For now, just check it's not null
        assertNotNull(className2);
    }
    
    /**
     * Test that findTestPositions correctly extracts test names from Tyr code
     */
    @Test
    public void testFindTestPositions() {
        String uri = "file:///tmp/Test.tyr";
        String tyrCode = """
            type TestClass {
                test "testMethod1" {
                    // test code
                }
                
                test "testMethod2" {
                    // test code
                }
            }
            """;
        
        List<TestHandler.TestPosition> positions = testHandler.findTestPositions(uri, tyrCode);
        
        assertNotNull(positions);
        assertEquals(2, positions.size());
        
        TestHandler.TestPosition pos1 = positions.get(0);
        assertEquals("testMethod1", pos1.testName);
        assertNotNull(pos1.fullTestName);
        assertTrue(pos1.line >= 0);
        
        TestHandler.TestPosition pos2 = positions.get(1);
        assertEquals("testMethod2", pos2.testName);
    }
    
    /**
     * Test that class name extraction works for files without src directory
     * This is a regression test for the issue where XML output handling failed
     * because the class name couldn't be correctly extracted
     */
    @Test
    public void testClassNameExtractionWithoutSrcDirectory() {
        // Simulate a file structure like: /path/to/conformance/0.7.0/accept/applicableFBOL/mar.tyr
        // where package.draupnir is in applicableFBOL/
        String uri = "file:///home/feldentm/tyr/conformance/0.7.0/accept/applicableFBOL/mar.tyr";
        
        // Create a temporary package.draupnir file for testing
        Path tempDir = null;
        Path packageFile = null;
        try {
            tempDir = Files.createTempDirectory("test-project");
            packageFile = tempDir.resolve("package.draupnir");
            Files.writeString(packageFile, "src=.\nname=test\n");
            
            // Create a test file
            Path testFile = tempDir.resolve("mar.tyr");
            Files.writeString(testFile, "type T { test \"use\" { } }");
            
            // The className should be based on the relative path from project root
            String className = testHandler.extractClassNameFromUri(testFile.toUri().toString());
            
            // With the new implementation, it should extract "mar" from the relative path
            assertNotNull(className);
            assertTrue(className.contains("mar") || className.equals("mar"));
            
        } catch (IOException e) {
            fail("Failed to create test files: " + e.getMessage());
        } finally {
            // Cleanup
            if (packageFile != null) {
                try { Files.deleteIfExists(packageFile); } catch (IOException e) {}
            }
            if (tempDir != null) {
                try { Files.deleteIfExists(tempDir); } catch (IOException e) {}
            }
        }
    }
}
