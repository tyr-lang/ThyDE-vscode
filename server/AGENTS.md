# LSP Server Development Rules

## Critical Rules

1. **Never print to stdout in production code**
   - The LSP protocol uses stdin/stdout for JSON-RPC communication
   - Any direct `System.out.println()` calls will corrupt the protocol framing
   - Use `System.err.println()` for all logging and diagnostic messages
   - This applies to all handlers and server code

2. **Child process output handling**
   - Child processes (e.g., tyr compiler) should have their output captured
   - Use `ProcessBuilder.redirectErrorStream(true)` to merge streams
   - Read output via `process.getInputStream()` into a buffer
   - Never let child process output leak to parent's stdout

3. **Build system**
   - Use `make` for all builds as defined in the project Makefile
   - Docker-based builds must run in containers and copy artifacts with proper permissions

## Implementation Guidance

### Logging in LSP Servers
```java
// CORRECT: Use stderr for logging
System.err.println("[INFO] Message");

// INCORRECT: Will break LSP protocol
System.out.println("[INFO] Message");
```

### Child Process Execution
```java
// CORRECT: Capture output in buffer
Process process = new ProcessBuilder("command", "args")
    .redirectErrorStream(true)
    .start();
String output = new String(process.getInputStream().readAllBytes());

// INCORRECT: Lets child output go to parent stdout
Process process = new ProcessBuilder("command", "args")
    .start();  // Output goes to parent stdout
```

## Verification

Before committing changes that affect I/O:
1. Check for any `System.out.println()` calls in server code
2. Verify child process output is captured, not inherited
3. Test with VS Code to ensure LSP protocol messages are properly formatted
