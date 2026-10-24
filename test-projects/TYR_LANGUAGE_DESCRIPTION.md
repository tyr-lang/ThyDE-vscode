# Tyr Language Description

## Overview

This document describes the **Tyr** programming language syntax, semantics, and project structure to enable AI agents to understand, analyze, and extend Tyr codebases. The description is based on the conformance test suite which contains hundreds of valid (`accept/`) and invalid (`fail/`) Tyr programs.

## Project Structure

Each Tyr project in the conformance suite is organized as follows:

```
project_name/
├── package.draupnir    # Package configuration (optional)
└── *.tyr               # Source files
```

### Package Configuration (`package.draupnir`)

Defines the package metadata:
```
src=.
name=test
```

- `src`: Source directory (usually `.` for current directory)
- `name`: Package name

### Multi-file Projects

Larger projects may have subdirectories with their own `.tyr` files. Cross-package access is controlled by visibility modifiers.

## Basic Syntax

### Comments

```tyr
// Single-line comment

/*
 * Multi-line comment
 * Can span multiple lines
 */

/**
 * Documentation comment
 * Used for types, functions, and other declarations
 */
```

### Identifiers

- Use standard Java/Scala naming conventions
- Case-sensitive
- Can contain letters, digits, and underscores
- Cannot start with a digit

## Type System

### Basic Types

| Type | Description | Literal Examples |
|------|-------------|------------------|
| `int` | Signed integer | `42`, `-7`, `0` |
| `bool` | Boolean | `true`, `false` |
| `String` | UTF-8 string | `"hello"`, `"\x31"` |
| `null` | Null type | `null` |
| `void` | No value | (no literals) |

### String Literals

Tyr supports various string escape sequences:
- Hexadecimal: `"\x31"` (UTF-8 byte sequence)
- Unicode: `"\u2622"`, `"\U002622"`
- Standard: `"\n"`, `"\t"`, `"\\"`, `"\""`

### Type Constructors

| Constructor | Description |
|-------------|-------------|
| `Type[T]` | Type of any value of type T |
| `Class[T]` | Class type for T |
| `Ref[T]` | Reference to T (mutable) |
| `StringLiteral` | Type of string literals |

### Template Types (Generics)

```tyr
// Generic type with constraint
class Box[T : Type[any]] {
  var x : T;
  new (x := x : T);
}

// Generic class with Class constraint
class Container[T : Class[Object]] {
  def get() : T = T ! this
}

// Multiple template parameters
class Pair[A : Type[any], B : Type[any]] {
  var first : A;
  var second : B;
}
```

### Type Aliases

```tyr
type Array := container.Array
type A2 := Array[int]

class T {
  type val x = new A2(1)
}
```

## Declarations

### Classes

```tyr
// Basic class
class T {
  class val name : String = "";
  
  def getName() : String = name;
}

// Class with inheritance
class S {
  class var value : int;
}

class T <: S {
  // Override parent field
  class var value : int;
}

// Abstract class
class AbstractClass <: abstract {
  def mustImplement() : int;
}

// Class with constructor
class Point {
  var x : int;
  var y : int;
  
  new (x := x : int, y := y : int);
}
```

### Interfaces

```tyr
interface I {
  def fun(x : int) : int = x  // Default implementation
}

class S <: abstract {
  def fun(x : int = 3) : int;  // Abstract, must be implemented
}

class T <: S, I {
  // Inherits from both interface and abstract class
  def fun(x : int) : int = x * 2;
}
```

### Types

```tyr
// Simple type
type T {
  type def size : int = 0;
}

// Type with template parameter
type G {
  type def size : int = 0;
}

class T[x : int] {
  type def size := G.size;  // Realize template def
}
```

### Visibility Modifiers

- `public`: Accessible from anywhere
- `protected`: Accessible within package
- `private`: Accessible only within the same type

```tyr
class T {
  private type val privateField = 1;
  protected type val protectedField = 2;
  public type val publicField = 3;
}
```

## Functions and Methods

### Method Declarations

```tyr
class Calculator {
  // Regular method
  def add(x : int, y : int) : int = x + y;
  
  // Method with default parameters
  def multiply(x : int, y : int = 1) : int = x * y;
  
  // Overridden method
  override def toString() : String = "Calculator";
}
```

### Entry Points

Methods marked with `entryPoint` can be called from external contexts:

```tyr
type T {
  type def fail <: entryPoint = false
  type def ok <: entryPoint = true
}
```

### External Functions

```tyr
type T {
  // Declare external function from C library
  type def rand : int extern c.rand;

  test "use" {
    rand() != rand()
  }
}
```

## Variables and Fields

### Variable Declarations

```tyr
type T {
  test "update" {
    var x = 4
    var y = x
    var z = y
    z = 0
    4 == x && 0 == z
  }
}
```

### Field Types

| Modifier | Meaning |
|----------|---------|
| `class val` | Class-level immutable field |
| `class var` | Class-level mutable field (shared state) |
| `type val` | Type-level immutable field |
| `type var` | Type-level mutable field |
| `public/protected/private` | Visibility modifiers |

```tyr
class T {
  class val constant : int = 42;
  class var counter : int = 0;
  
  def increment() : int {
    counter = counter + 1;
    counter
  }
}
```

## Control Structures

### If-Then-Else

```tyr
type T {
  test "if usage" {
    val x = 5;
    val result = if x > 0 true else false;
    result
  }
}
```

### Switch Expressions

```tyr
type Switch[default : bool] {
  type def f(x : int) = switch x {
      if 0 false
      if 7 true
      else default
    }
}
```

### Loops

```tyr
type T {
  test "while" {
    var i = 0;
    while i < 10 {
      i = i + 1;
    }
    10 == i
  }
  
  test "do while" {
    var i = 0;
    do {
      i = i + 1;
    } while i < 10;
    10 == i
  }
}
```

## Memory Management

### Object Creation and Destruction

```tyr
class Resource {
  new() {
    // Constructor logic
  }
  
  delete {
    // Destructor logic
    // Called when delete is invoked
  }
}

type T {
  test "use" {
    val r = new Resource();
    // Use resource
    delete r;
  }
}
```

### Reference Semantics

```tyr
type T {
  test "explicit" {
    var x = 4
    var y : Ref[int] = x  // y is a reference to x
    var z : Ref[Ref[int]] = y  // z is a reference to y
    z = 0
    0 == x && 0 == z  // All share the same underlying value
  }
}
```

## Object-Oriented Features

### Inheritance

```tyr
class Base {
  def baseMethod() : int = 1;
}

class Derived <: Base {
  override def baseMethod() : int = 2;
  
  def derivedMethod() : int = super.baseMethod();
}
```

### CRTP (Curiously Recurring Template Pattern)

```tyr
class Box[T : Class[Object]] {
  def get() : T = T ! this
}

class Base <: Box[Base] {
  test "use" {
    var b = (new Base).get();
    delete b
  }
}
```

### Implicit Conversions

```tyr
class Box[T : Type[any]] {
    def implicit : Box[Box[T]] = null
}
```

## Special Constructs

### Test Blocks

Test cases are defined with the `test` keyword:

```tyr
class T {
  test "test name" {
    // Test logic
    val result = someOperation();
    expected == result
  }
  
  // Test that expects compilation error
  test "error case" <: noCompile[ERROR_CODE_1, ERROR_CODE_2] {
    invalidCode()
  }
}
```

### Expected Compilation Errors

Tests can explicitly expect compilation errors using `noCompile`:

```tyr
type T {
  test "should fail" <: noCompile[NAM_NOT_FOUND_INEXISTENT] {
    nonexistentFunction()
  }
}
```

Common error codes:
- `SYN_PARSE_ERROR`: Syntax parsing error
- `SYN_AST_ERROR`: Abstract syntax tree error
- `SYN_ILLEGAL_THIS`: Illegal use of `this`
- `NAM_NOT_FOUND_INEXISTENT`: Reference to non-existent name
- `NAM_NOT_FOUND_OVERLOAD_SINGLE`: Single overload not found
- `NAM_DUPLICATE_DEFINITION`: Duplicate definition
- `TYP_ILLEGAL_EXPRESSION`: Illegal expression
- `TYP_ILLEGAL_EXPECTED_TYPE`: Type mismatch
- `TYP_INFERENCE_FAILED`: Type inference failed
- `TYP_NOT_REPRESENTABLE`: Type cannot be represented
- `TYP_NOT_A_CLASS`: Expected class but got something else
- `E_OOP_*`: Object-oriented errors (abstract, privacy, property invariance)

### Compiler Message Suppression

```tyr
type T <: suppressCompilerMessage["W_OOP_TRIVIAL_CAST"] {
  test "self" {
    Type[Object] == Class[Object] ! Type[Object]
  }
}
```

### Imports

#### Package-level Imports

```tyr
// In package.draupnir or at package level
src=.
name=test

// Import external packages
with other.package.Type;
```

#### Type-level Imports

```tyr
type T {
  with container.index_t
  with tyr.lang.container.index_t
  
  test "use" {
    var x : index_t;
    x = 0
  }
}
```

## Operators

### Arithmetic Operators

`+`, `-`, `*`, `/`, `%` (modulo)

### Comparison Operators

`==`, `!=`, `<`, `>`, `<=`, `>=`

### Logical Operators

`&&`, `||`, `!`

### Bitwise Operators

`&`, `|`, `^`, `~`, `<<`, `>>`

### Assignment

`=`, `+=`, `-=`, `*=`, `/=`

### Type Operations

- `!` : Cast operator (e.g., `String ! value`)
- `?` : Instanceof operator (e.g., `String ? value`)

## Literals

### Numeric Literals

- Decimal: `42`, `0`, `-7`
- Integer suffixes: `42U` (unsigned), `42i8`, `42u8`, `42i16`, etc.

### Boolean Literals

`true`, `false`

### String Literals

- Regular: `"hello"`
- With escapes: `"\n\t\r"`
- Hex escapes: `"\x31"` (UTF-8 bytes)
- Unicode escapes: `"\u2622"`, `"\U002622"`

### Character Literals

`'a'`, `\n'`, `\x41'`

### Null Literal

`null`

## Type Annotations

```tyr
// Explicit type annotation
var x : int = 5;

// Type annotation with Ref
var y : Ref[int] = x;

// Function return type
def f() : int = 42;

// Template parameter
type Container[T : Type[any]] { ... }
```

## Blocks and Scoping

### Code Blocks

```tyr
{
  val x = 1;
  val y = x + 1;
  x + y
}  // Returns 3
```

### Variable Shadowing

```tyr
{
  val x = 1;
  {
    val x = 2;  // Shadows outer x
    x  // Returns 2
  }
  x  // Returns 1
}
```

## Special Types

### Type Metadata

```tyr
class T {
  test "type metadata" {
    T.type : Type[Type[any]]
    T.class : Class[Type[any]]
  }
}
```

## Error Handling

Tyr uses a compile-time error checking approach. Runtime errors are minimal due to strong static typing.

## Common Patterns

### Singleton Pattern

```tyr
class Singleton {
  private new();
  
  public type val instance = new Singleton();
}
```

### Factory Pattern

```tyr
class Product {
  // Product implementation
}

class Factory {
  type def createProduct() : Product = new Product();
}
```

### Builder Pattern

```tyr
class Builder {
  var value : int = 0;
  
  def withValue(v : int) : Builder {
    value = v;
    this
  }
  
  def build() : Product = new Product(value);
}
```

## Conformance Test Suite Structure

The conformance test suite is organized by version:

```
conformance/
└── 0.6.0/
    ├── accept/      # Valid programs
    │   ├── feature1/
    │   │   ├── mar.tyr
    │   │   └── package.draupnir
    │   ├── feature2/
    │   │   └── main.tyr
    │   └── ...
    └── fail/        # Invalid programs (should produce errors)
        ├── ERROR_CATEGORY1/
        │   ├── test_case1/
        │   │   ├── mar.tyr
        │   │   └── package.draupnir
        │   └── test_case2/
        │       └── main.tyr
        └── ERROR_CATEGORY2/
            └── ...
```

### Test File Structure

Each test file typically contains:
1. Documentation comment explaining the test purpose
2. Type, class, or interface declarations
3. Test cases that verify the behavior
4. Cleanup code (using `delete`)

Example:

```tyr
/**
 * Test description explaining what is being tested
 */
type T {
  test "test name" {
    // Setup
    val x = new Something();
    
    // Operation
    val result = x.doSomething();
    
    // Verification
    expected == result
    
    // Cleanup
    delete x
  }
}
```

## Best Practices

1. **Memory Management**: Always pair `new` with `delete` to avoid memory leaks
2. **Type Safety**: Use explicit type annotations when the compiler cannot infer types
3. **Visibility**: Use the most restrictive visibility modifier possible
4. **Testing**: Include comprehensive test cases for all functionality
5. **Documentation**: Use documentation comments to explain non-obvious logic

## Common Pitfalls

1. **Class vs Type Fields**: `class val` and `type val` have different semantics
2. **Reference Semantics**: `Ref[T]` creates shared mutable state
3. **Template Constraints**: Ensure template parameters satisfy their constraints
4. **Visibility**: Protected members are only accessible within the same package
5. **Memory Leaks**: Forgetting to call `delete` on allocated objects

## Language Comparison

| Feature | Tyr | Java | Scala | Notes |
|---------|-----|------|-------|-------|
| Null safety | Strong | Weak | Mixed | Tyr has strict null checking |
| Generics | Templates | Generics | Generics | Tyr uses `: Type[T]` syntax |
| Memory management | Manual | Automatic | Automatic | Tyr uses `new`/`delete` |
| Visibility | public/protected/private | public/protected/private | Same | Similar semantics |
| Multiple inheritance | Yes (interfaces) | Yes (interfaces) | Yes (traits) | Tyr supports interface inheritance |
| Default parameters | Yes | No (overloading) | Yes | Tyr supports defaults |
| Pattern matching | Limited (switch) | Limited (switch) | Full | Tyr has `switch` expressions |
| Implicits | Yes | No | Yes | Tyr has implicit conversions |

## Tools Integration

### For AI Agents

When analyzing Tyr code:

1. **Parse the AST**: Understand the hierarchical structure of declarations
2. **Check test cases**: Tests provide executable specifications
3. **Review error cases**: The `fail/` directory shows common mistakes
4. **Trace dependencies**: Use `with` statements and imports to find dependencies
5. **Verify types**: Type annotations provide crucial information for understanding code

### For Code Generation

1. Always include proper memory management (`new`/`delete`)
2. Use appropriate visibility modifiers
3. Include comprehensive test cases
4. Follow existing naming conventions
5. Respect template constraints

---

This document provides a comprehensive overview of the Tyr language. For specific questions or advanced features not covered here, refer to the conformance test suite examples in the `accept/` and `fail/` directories.
