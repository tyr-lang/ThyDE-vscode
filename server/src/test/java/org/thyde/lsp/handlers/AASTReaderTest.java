package org.thyde.lsp.handlers;

import tyr.tooling.sdk.ast.*;
import ogss.common.java.api.Mode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Test for reading AAST files (out.aast.sg) using the updated Tyr Tooling SDK.
 * Verifies that the SDK can correctly parse binary AAST files and extract test information.
 */
public class AASTReaderTest {

    /**
     * Test that reads the conformance-test project's out.aast.sg file
     * and extracts test information from it.
     */
    @org.junit.jupiter.api.Test
    public void testReadConformanceTestAAST() throws IOException {
        Path aastFile = Path.of("../test-projects/conformance-test/out.aast.sg");
        
        assertTrue(Files.exists(aastFile), "AAST file should exist: " + aastFile.toAbsolutePath());
        
        OGFile ogFile = OGFile.open(aastFile, Mode.Read);
        assertNotNull(ogFile, "OGFile should not be null");
        
        List<tyr.tooling.sdk.ast.Test> foundTests = ogFile.Tests.stream()
            .collect(Collectors.toList());
        
        assertFalse(foundTests.isEmpty(), "Should find at least one test in the AAST file");
        
        boolean foundUseTest = foundTests.stream()
            .anyMatch(test -> "use".equals(test.getName()));
        assertTrue(foundUseTest, "Should find test named 'use'");
    }
    
    /**
     * Test that reads the simple-project's out.aast.sg file
     * and extracts test information from it.
     */
    @org.junit.jupiter.api.Test
    public void testReadSimpleProjectAAST() throws IOException {
        Path aastFile = Path.of("../test-projects/simple-project/out.aast.sg");
        
        assertTrue(Files.exists(aastFile), "AAST file should exist: " + aastFile.toAbsolutePath());
        
        OGFile ogFile = OGFile.open(aastFile, Mode.Read);
        assertNotNull(ogFile, "OGFile should not be null");
        
        List<tyr.tooling.sdk.ast.Test> foundTests = ogFile.Tests.stream()
            .collect(Collectors.toList());
        
        assertFalse(foundTests.isEmpty(), "Should find at least one test in the AAST file");
        
        boolean foundAdditionTest = foundTests.stream()
            .anyMatch(test -> "addition works".equals(test.getName()));
        boolean foundSubtractionTest = foundTests.stream()
            .anyMatch(test -> "subtraction works".equals(test.getName()));
        
        assertTrue(foundAdditionTest, "Should find test named 'addition works'");
        assertTrue(foundSubtractionTest, "Should find test named 'subtraction works'");
    }
    
    /**
     * Test that verifies position information is correctly extracted from tests
     */
    @org.junit.jupiter.api.Test
    public void testExtractTestPositions() throws IOException {
        Path aastFile = Path.of("../test-projects/conformance-test/out.aast.sg");
        
        assertTrue(Files.exists(aastFile), "AAST file should exist");
        
        OGFile ogFile = OGFile.open(aastFile, Mode.Read);
        
        List<tyr.tooling.sdk.ast.Test> foundTests = ogFile.Tests.stream()
            .collect(Collectors.toList());
        
        assertFalse(foundTests.isEmpty(), "Should find tests");
        
        for (tyr.tooling.sdk.ast.Test test : foundTests) {
            Position pos = test.getPos();
            assertNotNull(pos, "Test should have a position: " + test.getName());
            assertTrue(pos.getBeginLine() > 0, "Begin line should be positive");
            assertTrue(pos.getBeginColumn() >= 0, "Begin column should be non-negative");
            assertTrue(pos.getEndLine() >= pos.getBeginLine(), "End line should be >= begin line");
        }
    }
    
    /**
     * Test that verifies file name information can be extracted from FileNodes
     */
    @org.junit.jupiter.api.Test
    public void testExtractFileNames() throws IOException {
        Path aastFile = Path.of("../test-projects/simple-project/out.aast.sg");
        
        assertTrue(Files.exists(aastFile), "AAST file should exist");
        
        OGFile ogFile = OGFile.open(aastFile, Mode.Read);
        
        List<String> fileNames = new ArrayList<>();
        ogFile.FileNodes.stream().forEach(fileNode -> {
            Position filePos = fileNode.getPos();
            if (filePos != null && filePos.getFile() != null) {
                String fileName = filePos.getFile().getName();
                if (fileName != null) {
                    fileNames.add(fileName);
                }
            }
        });
        
        assertFalse(fileNames.isEmpty(), "Should find file names in the AAST file");
        
        boolean foundMathFile = fileNames.stream()
            .anyMatch(name -> name.contains("Math.tyr") || name.contains("Math"));
        assertTrue(foundMathFile, "Should find Math.tyr in file names: " + fileNames);
    }
    
    /**
     * Test that verifies the parent chain of tests (Test -> Class -> Package)
     */
    @org.junit.jupiter.api.Test
    public void testExtractTestParentChain() throws IOException {
        Path aastFile = Path.of("../test-projects/simple-project/out.aast.sg");
        
        assertTrue(Files.exists(aastFile), "AAST file should exist");
        
        OGFile ogFile = OGFile.open(aastFile, Mode.Read);
        
        List<tyr.tooling.sdk.ast.Test> foundTests = ogFile.Tests.stream()
            .collect(Collectors.toList());
        
        assertFalse(foundTests.isEmpty(), "Should find tests");
        
        for (tyr.tooling.sdk.ast.Test test : foundTests) {
            Node parent = test.getParent();
            assertNotNull(parent, "Test should have a parent");
            assertTrue(parent instanceof NamedMember, "Parent should be a NamedMember");
            
            NamedMember parentMember = (NamedMember) parent;
            assertNotNull(parentMember.getName(), "Parent should have a name");
        }
    }
}
