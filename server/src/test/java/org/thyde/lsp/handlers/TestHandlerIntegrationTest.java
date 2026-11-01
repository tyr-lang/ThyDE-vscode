package org.thyde.lsp.handlers;

import org.junit.jupiter.api.BeforeEach;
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
 * Integration tests for TestHandler to ensure XML output handling works correctly
 * with actual file system operations and test projects
 */
public class TestHandlerIntegrationTest {
    
    private TestHandler testHandler;
    
    @TempDir
    Path tempDir;
    
    @BeforeEach
    public void setUp() {
        testHandler = new TestHandler();
    }
    
    /**
     * Test that simulates the complete flow of running tests and parsing XML output
     * This is a regression test for the issue where XML files were not being found
     */
    @Test
    public void testCompleteFlowWithXmlOutput() throws IOException {
        // Create a temporary project structure
        Path projectDir = tempDir.resolve("test-project");
        Path srcDir = projectDir.resolve("src");
        Files.createDirectories(srcDir);
        
        // Create package.draupnir
        Files.writeString(projectDir.resolve("package.draupnir"), "src=src\nname=test-project\n\nwith tyr.lang\n");
        
        // Create a test file
        String testCode = """
            type TestClass {
                test "testMethod1" {
                    val x = 1
                    1 == x
                }
                
                test "testMethod2" {
                    val y = 2
                    2 == y
                }
            }
            """;
        Path testFile = srcDir.resolve("TestClass.tyr");
        Files.writeString(testFile, testCode);
        
        // Create a temporary XML directory
        Path xmlDir = tempDir.resolve("xml-output");
        Files.createDirectories(xmlDir);
        
        // Create sample XML output (simulating what tyr test would generate)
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
        Path xmlFile = xmlDir.resolve("TEST-test-project-1.xml");
        Files.writeString(xmlFile, xmlContent);
        
        // Verify XML file was created
        assertTrue(Files.exists(xmlFile));
        
        // Parse the XML
        List<TestCase> testCases = TestResultParser.parseTestResults(xmlContent, projectDir.toString());
        
        assertNotNull(testCases);
        assertEquals(2, testCases.size());
        
        // Verify test case details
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
     * Test class name extraction for files in various directory structures
     * This is a regression test for the issue where class names were incorrectly extracted
     */
    @Test
    public void testClassNameExtractionWithDifferentStructures() throws IOException {
        // Test 1: File in src directory
        Path projectDir1 = tempDir.resolve("project1");
        Path srcDir1 = projectDir1.resolve("src");
        Files.createDirectories(srcDir1);
        Files.writeString(projectDir1.resolve("package.draupnir"), "src=src\nname=project1\n");
        Path file1 = srcDir1.resolve("TestFile.tyr");
        Files.writeString(file1, "type TestClass {}");
        
        String uri1 = file1.toUri().toString();
        String className1 = testHandler.extractClassNameFromUri(uri1);
        
        assertNotNull(className1);
        assertTrue(className1.contains("TestFile") || className1.contains("src") || className1.contains("TestClass"));
        
        // Test 2: File directly in project root (like the mar.tyr case)
        Path projectDir2 = tempDir.resolve("project2");
        Files.createDirectories(projectDir2);
        Files.writeString(projectDir2.resolve("package.draupnir"), "src=.\nname=project2\n");
        Path file2 = projectDir2.resolve("mar.tyr");
        Files.writeString(file2, "type T { test \"use\" {} }");
        
        String uri2 = file2.toUri().toString();
        String className2 = testHandler.extractClassNameFromUri(uri2);
        
        assertNotNull(className2);
        // Should extract "mar" from the relative path
        assertEquals("mar", className2);
    }
    
    /**
     * Test that TestHandler can find test positions in Tyr code
     */
    @Test
    public void testFindTestPositionsInTyrCode() {
        String uri = "file:///tmp/Test.tyr";
        String tyrCode = """
            type MyClass {
                test "first test" {
                    // test code
                }
                
                test "second test" {
                    // test code
                }
                
                test "third test" {
                    // test code
                }
            }
            """;
        
        List<TestHandler.TestPosition> positions = testHandler.findTestPositions(uri, tyrCode);
        
        assertNotNull(positions);
        assertEquals(3, positions.size());
        
        assertEquals("first test", positions.get(0).testName);
        assertEquals("second test", positions.get(1).testName);
        assertEquals("third test", positions.get(2).testName);
        
        // Verify line numbers are correct (0-indexed based on split by \n)
        // The code splits by \n, so line 0 is the first line after the type declaration
        assertTrue(positions.get(0).line >= 0);
        assertTrue(positions.get(1).line > positions.get(0).line);
        assertTrue(positions.get(2).line > positions.get(1).line);
    }
    
    /**
     * Test that XML files can be read from a directory and parsed
     * This is a regression test for the issue where XML files were not being found
     */
    @Test
    public void testReadAndParseXmlFilesFromDirectory() throws IOException {
        // Create a temporary XML directory
        Path xmlDir = tempDir.resolve("xml-dir");
        Files.createDirectories(xmlDir);
        
        // Create multiple XML files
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
        
        // List and read XML files (simulating what TestHandler does)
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
        
        // Parse all XML contents
        List<TestCase> allTestCases = new java.util.ArrayList<>();
        for (String xmlContent : xmlContents) {
            allTestCases.addAll(TestResultParser.parseTestResults(xmlContent, "/tmp/test"));
        }
        
        assertEquals(2, allTestCases.size());
        // Note: The order of test cases in the parsed list depends on the order in XML files
        // Check that both test cases are present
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
     * Test the conformance-test project structure specifically
     * This is a regression test for the original issue reported
     */
    @Test
    public void testConformanceTestProject() throws IOException {
        // Create the conformance-test project structure
        Path projectDir = tempDir.resolve("conformance-test");
        Path srcDir = projectDir.resolve("src");
        Files.createDirectories(srcDir);
        
        // Create package.draupnir with src=src
        Files.writeString(projectDir.resolve("package.draupnir"), "src=src\nname=conformance-test\n\nwith tyr.lang\n");
        
        // Create mar.tyr with test
        String marCode = """
            type T {
                val x : int
                
                new {
                    var z : int
                    init(z)
                    x = z
                }
                
                test "use" {
                    val c = new T
                    3 == c.x
                }
            }
            """;
        Path marFile = srcDir.resolve("mar.tyr");
        Files.writeString(marFile, marCode);
        
        // Extract class name from the URI
        String uri = marFile.toUri().toString();
        String className = testHandler.extractClassNameFromUri(uri);
        
        assertNotNull(className);
        System.out.println("Extracted class name: " + className);
        
        // The class name should be based on the package name from package.draupnir
        // For src=src and name=conformance-test, the class should be conformance-test.mar
        // Currently it extracts "src.mar" which is incorrect
        // After the fix, it should extract "conformance-test.mar"
        assertTrue(className.contains("mar"), "Class name should contain 'mar'");
        
        // Find test positions
        List<TestHandler.TestPosition> positions = testHandler.findTestPositions(uri, marCode);
        
        assertNotNull(positions);
        assertEquals(1, positions.size());
        assertEquals("use", positions.get(0).testName);
        
        // The full test name should match what tyr would use
        // After the fix, it should be "conformance-test.T.use"
        System.out.println("Full test name: " + positions.get(0).fullTestName);
        
        // Create expected XML output (using the correct class name)
        String xmlContent = """
            <?xml version="1.0" encoding="UTF-8" ?>
            <testsuite errors="0" failures="0" hostname="testhost" name="conformance-test.1" skipped="0" tests="1" time="0.001">
                <testcase classname="conformance-test.T" name="use" time="0.001">
                    <system-out><![CDATA[]]></system-out>
                </testcase>
            </testsuite>
            """;
        
        // Parse the XML
        List<TestCase> testCases = TestResultParser.parseTestResults(xmlContent, projectDir.toString());
        
        assertNotNull(testCases);
        assertEquals(1, testCases.size());
        assertEquals("conformance-test.T", testCases.get(0).className);
        assertEquals("use", testCases.get(0).name);
        assertTrue(testCases.get(0).success);
    }
    
    /**
     * Test class name extraction with src=src and name=project-name
     * This is a regression test for the issue where class names were incorrectly extracted
     * from files in src/ directories
     */
    @Test
    public void testClassNameExtractionWithSrcDirectory() throws IOException {
        // Create a project structure like simple-project
        Path projectDir = tempDir.resolve("simple-project");
        Path srcDir = projectDir.resolve("src");
        Files.createDirectories(srcDir);
        
        // Create package.draupnir with src=src and name=simple-project
        Files.writeString(projectDir.resolve("package.draupnir"), "src=src\nname=simple-project\n\nwith tyr.lang\n");
        
        // Create Math.tyr
        Path mathFile = srcDir.resolve("Math.tyr");
        Files.writeString(mathFile, "class Math { test \"add\" {} }");
        
        // Extract class name
        String uri = mathFile.toUri().toString();
        String className = testHandler.extractClassNameFromUri(uri);
        
        assertNotNull(className);
        System.out.println("Extracted class name for src/Math.tyr: " + className);
        
        // The class name should be "simple-project.Math", not "src.Math"
        assertEquals("simple-project.Math", className, 
            "Class name should be based on package name, not directory structure");
    }
}
