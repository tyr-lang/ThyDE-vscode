# Tyr Language Cheat Sheet

## Quick Reference

This cheat sheet provides a quick overview of the Tyr programming language syntax and common patterns.

---

## Table of Contents

1. [Basic Syntax](#basic-syntax)
2. [Type System](#type-system)
3. [Declarations](#declarations)
4. [Control Structures](#control-structures)
5. [Memory Management](#memory-management)
6. [Templates](#templates)
7. [Common Patterns](#common-patterns)
8. [Error Codes](#error-codes)

---

## Basic Syntax

### Comments
```tyr
// Single line
/* Multi line */
/** Documentation */
```

### File Types
- `.tyr` - Source code
- `package.draupnir` - Package configuration

---

## Type System

### Primitive Types
```tyr
int      // Signed integer
bool     // true, false
String   // UTF-8 string
null     // Null value
void     // No value
```

### Type Constructors
```tyr
Type[T]      // Type of any value of type T
Class[T]     // Class type for T
Ref[T]       // Mutable reference to T
StringLiteral // Type of string literals
```

### Literals
```tyr
42           // int
42U          // unsigned int
42i8         // 8-bit signed int
42u8         // 8-bit unsigned int
true, false  // bool
"string"     // String
"\x31"      // String with hex escape (UTF-8)
"\u2622"    // String with Unicode escape
"\U002622" // String with long Unicode escape
null         // null
```

---

## Declarations

### Package Configuration
```tyr
// package.draupnir
src=.
name=packageName
```

### Imports
```tyr
// Package-level
with package.name.Type;

// Type-level
type T {
  with container.index_t
  // Use index_t here
}
```

### Classes
```tyr
class ClassName {
  // Fields
  class val constant : int = 42;
  class var shared : int;
  
  // Constructor
  new (param := param : int) {
    shared = param;
  }
  
  // Destructor
  delete {
    // Cleanup code
  }
  
  // Method
  def methodName(param : int) : int {
    param * 2
  }
  
  // Test
  test "test name" {
    val obj = new ClassName(21);
    val result = obj.methodName(2);
    delete obj;
    42 == result
  }
}
```

### Interfaces
```tyr
interface InterfaceName {
  def abstractMethod(param : int) : int;
  def defaultMethod(param : int) : int = param;
}
```

### Types
```tyr
type TypeName [T : Type[any]] {
  type def size : int = 0;
  
  test "test" {
    0 == size()
  }
}
```

### Visibility Modifiers
```tyr
private type val privateField : int = 1;
protected type val protectedField : int = 2;
public type val publicField : int = 3;
```

---

## Control Structures

### If-Then-Else
```tyr
if condition {
  // true branch
} else {
  // false branch
}

// Expression form
val result = if condition true else false;
```

### Switch
```tyr
val result = switch value {
  if 0 "zero"
  if 1 "one"
  else "other"
};
```

### While
```tyr
while condition {
  // loop body
}

do {
  // loop body
} while condition;
```

### Blocks
```tyr
{
  val x = 1;
  val y = x + 1;
  x + y  // Returns 3 (last expression)
}
```

---

## Memory Management

### Allocation
```tyr
val obj = new ClassName(args);
var obj = new ClassName(args);  // Mutable reference
```

### Deallocation
```tyr
delete obj;
```

### References
```tyr
var x = 4;
var y : Ref[int] = x;  // y references x
var z : Ref[Ref[int]] = y;  // z references y

y = 5;  // Also changes x!
```

---

## Templates

### Basic Template
```tyr
class Container[T : Type[any]] {
  var value : T;
  
  new (value := value : T);
  
  def get() : T = value;
}
```

### Class Constraint
```tyr
class Box[T : Class[Object]] {
  def get() : T = T ! this;
}
```

### Multiple Parameters
```tyr
class Pair[A : Type[any], B : Type[any]] {
  var first : A;
  var second : B;
}
```

### Type Aliases
```tyr
type Array := container.Array;
type IntArray := Array[int];
```

---

## Common Patterns

### Singleton
```tyr
class Singleton {
  private new();
  public type val instance = new Singleton();
}
```

### Factory
```tyr
class Factory {
  type def create() : Product = new Product();
}
```

### Builder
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

### Inheritance
```tyr
class Base {
  def method() : int = 1;
}

class Derived <: Base {
  override def method() : int = 2;
  
  def parentMethod() : int = super.method();
}
```

### Interface Implementation
```tyr
interface Comparable[T : Type[any]] {
  def compareTo(other : T) : int;
}

class Person <: Comparable[Person] {
  var name : String;
  
  override def compareTo(other : Person) : int {
    String.compare(name, other.name)
  }
}
```

### CRTP (Curiously Recurring Template Pattern)
```tyr
class Box[T : Class[Object]] {
  def get() : T = T ! this;
}

class Base <: Box[Base] {
  // Can use get() to return Base
}
```

---

## Test Patterns

### Basic Test
```tyr
test "test name" {
  val result = operation();
  expected == result
}
```

### Test with Setup/Cleanup
```tyr
test "test with resource" {
  val resource = new Resource();
  val result = resource.use();
  delete resource;
  expected == result
}
```

### Error Test
```tyr
test "should fail" <: noCompile[ERROR_CODE] {
  invalidOperation();
}
```

### Multiple Error Codes
```tyr
test "multiple errors" <: noCompile[ERROR_1, ERROR_2, ERROR_3] {
  // Code that can produce any of these errors
}
```

---

## Error Codes

### Syntax Errors (SYN_*)
- `SYN_PARSE_ERROR` - General parsing error
- `SYN_AST_ERROR` - Abstract syntax tree error
- `SYN_ILLEGAL_THIS` - Invalid use of `this`

### Name Errors (NAM_*)
- `NAM_NOT_FOUND_INEXISTENT` - Name not defined
- `NAM_NOT_FOUND_OVERLOAD_SINGLE` - Single overload not found
- `NAM_NOT_FOUND_OVERLOAD_AMBIGUOUS` - Ambiguous overload
- `NAM_DUPLICATE_DEFINITION` - Duplicate name definition

### Type Errors (TYP_*)
- `TYP_ILLEGAL_EXPRESSION` - Invalid expression
- `TYP_ILLEGAL_EXPECTED_TYPE` - Type mismatch
- `TYP_INFERENCE_FAILED` - Type inference failed
- `TYP_NOT_REPRESENTABLE` - Type cannot be represented
- `TYP_NOT_A_CLASS` - Expected class but got type

### Semantic Errors (E_*)
- `E_OOP_ABSTRACT` - Abstract method not implemented
- `E_OOP_PROPERTY_INVARIANCE` - Property invariance violation
- `E_OOP_PRIVACY_VIOLATED` - Privacy violation
- `E_OOP_ILLEGAL_LIFETIME` - Illegal lifetime

---

## Operators

### Arithmetic
`+`, `-`, `*`, `/`, `%`

### Comparison
`==`, `!=`, `<`, `>`, `<=`, `>=`

### Logical
`&&`, `||`, `!`

### Bitwise
`&`, `|`, `^`, `~`, `<<`, `>>`

### Assignment
`=`, `+=`, `-=`, `*=`, `/=`

### Type Operators
- `!` - Cast: `TargetType ! value`
- `?` - Instanceof: `Type ? value`

---

## Special Features

### Entry Points
```tyr
type def myEntry : bool <: entryPoint = true;
```

### External Functions
```tyr
type def rand : int extern c.rand;
```

### Compiler Message Suppression
```tyr
type T <: suppressCompilerMessage["W_OOP_TRIVIAL_CAST"] {
  // Code that would generate warning
}
```

### String Escapes
```tyr
"\n"   // Newline
"\t"   // Tab
"\r"   // Carriage return
"\\"   // Backslash
"\""   // Double quote
"\x31" // UTF-8 byte (hex)
"\u2622" // Unicode code point (4 hex digits)
"\U002622" // Unicode code point (8 hex digits)
```

---

## Quick Examples

### Hello World (conceptual)
```tyr
type Hello {
  type def main <: entryPoint = {
    "Hello, World!"
  }
}
```

### Simple Class
```tyr
class Counter {
  class var count : int = 0;
  
  def increment() : int {
    count = count + 1;
    count
  }
  
  test "counting" {
    val c = new Counter();
    val r1 = c.increment();
    val r2 = c.increment();
    delete c;
    1 == r1 && 2 == r2
  }
}
```

### Generic Container
```tyr
class Stack[T : Type[any]] {
  var items : Array[T];
  var size : int = 0;
  
  new (capacity : int = 10) {
    items = new Array[T](capacity);
  }
  
  def push(item : T) : void {
    items[size] = item;
    size = size + 1;
  }
  
  def pop() : T {
    size = size - 1;
    items[size]
  }
  
  delete {
    delete items;
  }
  
  test "stack operations" {
    val s = new Stack[int](5);
    s.push(1);
    s.push(2);
    val r = 2 == s.pop() && 1 == s.pop();
    delete s;
    r
  }
}
```

---

## Common Pitfalls

1. **Memory Leaks**
   - Always pair `new` with `delete`
   - Use blocks to ensure cleanup

2. **Reference Semantics**
   - `Ref[T]` creates shared mutable state
   - Be careful with aliasing

3. **Template Constraints**
   - `T : Type[any]` accepts any type
   - `T : Class[Object]` only accepts class types
   - Respect the constraints

4. **Visibility**
   - `private`: Only within the same type
   - `protected`: Within the same package
   - `public`: Anywhere

5. **Type Inference**
   - Not always possible
   - Add explicit type annotations when needed

---

## File Organization

### Single-file Test
```
accept/testName/
└── mar.tyr
```

### Multi-file Test
```
accept/testName/
├── package.draupnir
├── main.tyr
└── helper.tyr
```

### Package with Subpackages
```
accept/testName/
├── package.draupnir
├── main.tyr
└── subpackage/
    ├── package.draupnir
    └── sub.tyr
```

---

For more detailed information, see:
- `TYR_LANGUAGE_DESCRIPTION.md` - Full language description
- `AGENTS.md` - Guidelines for AI agents

---

*This cheat sheet is based on the Tyr 0.6.0 conformance test suite.*
