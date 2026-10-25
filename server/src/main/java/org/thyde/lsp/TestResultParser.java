package org.thyde.lsp;

import javax.xml.parsers.*;
import org.w3c.dom.*;
import org.xml.sax.InputSource;

import java.io.StringReader;
import java.util.*;

/**
 * Parser für JUnit XML Testergebnisse
 */
public class TestResultParser {
    
    public static class TestCase {
        public final String className;
        public final String name;
        public final String fileName;
        public final double time;
        public final boolean success;
        public final String errorMessage;
        public final String errorType;
        public final String failureMessage;
        public final String failureType;
        public final boolean skipped;
        
        public TestCase(String className, String name, String fileName, double time, 
                       boolean success, String errorMessage, String errorType,
                       String failureMessage, String failureType, boolean skipped) {
            this.className = className;
            this.name = name;
            this.fileName = fileName;
            this.time = time;
            this.success = success;
            this.errorMessage = errorMessage;
            this.errorType = errorType;
            this.failureMessage = failureMessage;
            this.failureType = failureType;
            this.skipped = skipped;
        }
        
        public String getFullName() {
            return className + "." + name;
        }
        
        public String getDisplayName() {
            // Extrahieren des einfachen Klassennamens aus dem vollen Pfad
            String simpleClassName = className;
            int lastDot = className.lastIndexOf('.');
            if (lastDot >= 0) {
                simpleClassName = className.substring(lastDot + 1);
            }
            return simpleClassName + "." + name;
        }
    }
    
    public static class TestSuite {
        public final String name;
        public final int tests;
        public final int failures;
        public final int errors;
        public final int skipped;
        public final double time;
        public final List<TestCase> testCases;
        
        public TestSuite(String name, int tests, int failures, int errors, int skipped, double time) {
            this.name = name;
            this.tests = tests;
            this.failures = failures;
            this.errors = errors;
            this.skipped = skipped;
            this.time = time;
            this.testCases = new ArrayList<>();
        }
    }
    
    /**
     * Parst JUnit XML und extrahiert alle TestCases
     */
    public static List<TestCase> parseTestResults(String xmlContent, String projectRoot) {
        List<TestCase> allTestCases = new ArrayList<>();
        
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            DocumentBuilder builder = factory.newDocumentBuilder();
            Document document = builder.parse(new InputSource(new StringReader(xmlContent)));
            
            NodeList testSuites = document.getElementsByTagName("testsuite");
            
            for (int i = 0; i < testSuites.getLength(); i++) {
                Element testSuiteElement = (Element) testSuites.item(i);
                TestSuite testSuite = parseTestSuite(testSuiteElement);
                allTestCases.addAll(testSuite.testCases);
            }
            
        } catch (Exception e) {
            System.err.println("[ERROR] Fehler beim Parsen der JUnit XML: " + e.getMessage());
        }
        
        return allTestCases;
    }
    
    private static TestSuite parseTestSuite(Element testSuiteElement) {
        String name = testSuiteElement.getAttribute("name");
        int tests = Integer.parseInt(getAttribute(testSuiteElement, "tests", "0"));
        int failures = Integer.parseInt(getAttribute(testSuiteElement, "failures", "0"));
        int errors = Integer.parseInt(getAttribute(testSuiteElement, "errors", "0"));
        int skipped = Integer.parseInt(getAttribute(testSuiteElement, "skipped", "0"));
        double time = Double.parseDouble(getAttribute(testSuiteElement, "time", "0"));
        
        TestSuite suite = new TestSuite(name, tests, failures, errors, skipped, time);
        
        NodeList testCases = testSuiteElement.getElementsByTagName("testcase");
        for (int i = 0; i < testCases.getLength(); i++) {
            Element testCaseElement = (Element) testCases.item(i);
            TestCase testCase = parseTestCase(testCaseElement);
            suite.testCases.add(testCase);
        }
        
        return suite;
    }
    
    private static TestCase parseTestCase(Element testCaseElement) {
        String className = testCaseElement.getAttribute("classname");
        String name = testCaseElement.getAttribute("name");
        double time = Double.parseDouble(getAttribute(testCaseElement, "time", "0"));
        
        // Extrahiere Dateinamen aus dem className
        String fileName = convertClassNameToFileName(className);
        
        boolean success = true;
        String errorMessage = null;
        String errorType = null;
        String failureMessage = null;
        String failureType = null;
        boolean skipped = false;
        
        // Prüfe auf Error
        NodeList errorNodes = testCaseElement.getElementsByTagName("error");
        if (errorNodes.getLength() > 0) {
            Element errorElement = (Element) errorNodes.item(0);
            errorMessage = errorElement.getAttribute("message");
            errorType = errorElement.getAttribute("type");
            success = false;
        }
        
        // Prüfe auf Failure
        NodeList failureNodes = testCaseElement.getElementsByTagName("failure");
        if (failureNodes.getLength() > 0) {
            Element failureElement = (Element) failureNodes.item(0);
            failureMessage = failureElement.getAttribute("message");
            failureType = failureElement.getAttribute("type");
            success = false;
        }
        
        // Prüfe auf Skipped
        NodeList skippedNodes = testCaseElement.getElementsByTagName("skipped");
        if (skippedNodes.getLength() > 0) {
            skipped = true;
        }
        
        return new TestCase(className, name, fileName, time, success, 
                          errorMessage, errorType, failureMessage, failureType, skipped);
    }
    
    private static String getAttribute(Element element, String name, String defaultValue) {
        String value = element.getAttribute(name);
        return value.isEmpty() ? defaultValue : value;
    }
    
    /**
     * Konvertiert einen Java-ähnlichen Klassennamen in einen Dateinamen
     * z.B.: "simple-project.Math" -> "Math.tyr"
     */
    private static String convertClassNameToFileName(String className) {
        // Ersetze Paket-Trenner durch Dateisystem-Trenner
        String filePath = className.replace('.', '/');
        
        // Füge .tyr Extension hinzu
        return filePath + ".tyr";
    }
}
