package org.thyde.lsp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link TyrCompilerProxy} executable resolution.
 * These tests do not require the tyr compiler to be installed:
 * absolute paths must pass through unchanged and unresolvable bare names
 * must fall back to the original name.
 */
public class TyrCompilerProxyTest {

    @Test
    @DisplayName("Absolute path is used as-is")
    void absolutePathPreserved() {
        String original = TyrCompilerProxy.getTyrExecutable();
        try {
            TyrCompilerProxy.setTyrExecutable("/opt/tyr/bin/tyr");
            assertEquals("/opt/tyr/bin/tyr", TyrCompilerProxy.getTyrExecutable());
        } finally {
            TyrCompilerProxy.setTyrExecutable(original);
        }
    }

    @Test
    @DisplayName("Path containing a directory separator is used as-is")
    void relativePathWithDirectoryPreserved() {
        String original = TyrCompilerProxy.getTyrExecutable();
        try {
            TyrCompilerProxy.setTyrExecutable("bin/tyr");
            assertEquals("bin/tyr", TyrCompilerProxy.getTyrExecutable());
        } finally {
            TyrCompilerProxy.setTyrExecutable(original);
        }
    }

    @Test
    @DisplayName("Unresolvable bare name falls back to the original name")
    void unresolvableBareNameFallsBack() {
        String original = TyrCompilerProxy.getTyrExecutable();
        try {
            TyrCompilerProxy.setTyrExecutable("thyde-definitely-not-a-real-binary-xyz");
            assertEquals("thyde-definitely-not-a-real-binary-xyz", TyrCompilerProxy.getTyrExecutable());
        } finally {
            TyrCompilerProxy.setTyrExecutable(original);
        }
    }

    @Test
    @DisplayName("Resolvable bare name is resolved via the user's shell")
    void resolvableBareNameResolved() {
        String original = TyrCompilerProxy.getTyrExecutable();
        try {
            // 'sh' exists on any POSIX system; resolution must yield an absolute path
            TyrCompilerProxy.setTyrExecutable("sh");
            String resolved = TyrCompilerProxy.getTyrExecutable();
            assertTrue(resolved.contains("/"),
                "Expected absolute path for 'sh' but got: " + resolved);
            assertTrue(resolved.endsWith("/sh"),
                "Expected path ending in /sh but got: " + resolved);
        } finally {
            TyrCompilerProxy.setTyrExecutable(original);
        }
    }
}
