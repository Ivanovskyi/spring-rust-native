# Spring Boot + Rust Polyglot Execution via Project Panama

This project demonstrates how to execute high-performance Rust code directly inside a Spring Boot application at the method level. It showcases two distinct integration patterns using Java's modern Foreign Function & Memory API (Project Panama):

- **Primitive Passing (Math):** High-speed, in-memory integer addition with zero allocation overhead
- **Memory Management (Strings):** Safe cross-boundary string transformation handling managed Java UTF-16 strings and unmanaged Rust UTF-8 heap memory without memory leaks
- Please note that GraalVM is completely optional, as this setup runs natively on any standard OpenJDK 22 or newer using Java's built-in Foreign Function & Memory API.

## 🏗️ Polyglot Architecture & Data Flow

### 1. Primitive Math Flow (Zero Allocation)

```
[ Java Primitive Ints ] ─(CPU Registers)──► [ Rust add_numbers() ] ──► [ Return Int ]
```

### 2. Complex String Flow (Off-Heap Allocation)

```
[ Java String ] ──► (Arena Allocator) ──► [ Native UTF-8 Pointer ]
│
▼
[ Java Controller ] ◄── (Reinterpret Pointer) ◄── [ Rust Memory Pointer ]
│                                          ▲
▼                                          │
(Call free_rust_string) ────────────────────────────┘
```

**Primitives:** Values (like int) are passed directly using standard CPU registers, requiring no memory allocation or cleanup.

**Strings:** Java allocates off-heap native memory using an Arena and passes a raw memory pointer to Rust. Rust runs its logic, allocates a new string on its native heap, and returns the pointer. Java reads it and then explicitly requests Rust to release that native allocation to prevent memory leaks.

## 🦀 1. The Rust Component (greeting)

### Project Structure

```
greeting/
├── Cargo.toml
└── src
    └── lib.rs
```

### Configuration (Cargo.toml)

```toml
[package]
name = "greeting"
version = "0.1.0"
edition = "2024"

[lib]
crate-type = ["cdylib"] # Compiles into a dynamic library (.so on Linux)
```

### Source Code (src/lib.rs)

```rust
use std::ffi::{CStr, CString};
use std::os::raw::c_char;

#[unsafe(no_mangle)]
pub extern "C" fn greet_user(name_ptr: *const c_char) -> *mut c_char {
    if name_ptr.is_null() {
        return std::ptr::null_mut();
    }

    // 1. Safely convert raw pointer from Java into a Rust string slice
    let c_str = unsafe { CStr::from_ptr(name_ptr) };
    let name = match c_str.to_str() {
        Ok(s) => s,
        Err(_) => "Guest",
    };

    // 2. Perform native string manipulation
    let greeting = format!("Hello, {}! This message was generated directly in Rust.", name);

    // 3. Convert back to a C-compatible string pointer to return to Java
    let c_string = match CString::new(greeting) {
        Ok(cs) => cs,
        Err(_) => return std::ptr::null_mut(),
    };

    // Relinquish memory ownership to Java's process lifecycle
    c_string.into_raw()
}

#[unsafe(no_mangle)]
pub extern "C" fn free_rust_string(ptr: *mut c_char) {
    // 4. Memory Clean up: Safely drop Rust's string memory allocation
    if !ptr.is_null() {
        unsafe {
            let _ = CString::from_raw(ptr);
        }
    }
}
```

### Compilation Command

From inside your greeting/ Rust project folder, execute:

```bash
cargo build --release
```

**Output Library File:** `target/release/libgreeting.so`

### The Spring Boot Component

### Requirements

- Java SDK: 22 or newer (Successfully compiled and run on Java 25)
- Dependencies: Spring Web (spring-boot-starter-web)

### Source Code (GreetingController.java)

```java
package com.rust.example.demo;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;

@RestController
public class GreetingController {

    private static final MethodHandle rustGreet;
    private static final MethodHandle rustFree;

    static {
        // 1. Load the compiled Rust library (Java drops 'lib' prefix and '.so' suffix)
        System.loadLibrary("greeting"); 

        Linker linker = Linker.nativeLinker();
        SymbolLookup lookup = SymbolLookup.loaderLookup();

        // 2. Map greet_user function (takes address pointer, returns address pointer)
        MemorySegment greetSymbol = lookup.find("greet_user").orElseThrow();
        FunctionDescriptor greetDesc = FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS);
        rustGreet = linker.downcallHandle(greetSymbol, greetDesc);

        // 3. Map free_rust_string function (takes address pointer, returns void)
        MemorySegment freeSymbol = lookup.find("free_rust_string").orElseThrow();
        FunctionDescriptor freeDesc = FunctionDescriptor.ofVoid(ValueLayout.ADDRESS);
        rustFree = linker.downcallHandle(freeSymbol, freeDesc);
    }

    @GetMapping("/greet")
    public String greet(@RequestParam(defaultValue = "Developer") String name) {
        // Manage off-heap native memory lifecycle safely per-request via a Confined Arena
        try (Arena arena = Arena.ofConfined()) {
            
            // Allocate native memory and write the Java String as a null-terminated UTF-8 string
            MemorySegment nativeName = arena.allocateFrom(name);

            // Invoke the Rust function passing the pointer address
            MemorySegment nativeResultPointer = (MemorySegment) rustGreet.invokeExact(nativeName);

            if (nativeResultPointer.equals(MemorySegment.NULL)) {
                return "Error processing string in native execution environment.";
            }

            // Interpret the returned pointer address as a readable Java string
            String javaResponse = nativeResultPointer.reinterpret(Long.MAX_VALUE).getString(0);

            // Free the pointer allocation inside Rust's memory allocator boundary
            rustFree.invokeExact(nativeResultPointer);

            return javaResponse;

        } catch (Throwable e) {
            throw new RuntimeException("Native communication failure", e);
        }
    }
}
```
## 🦀 2. The Rust Component (add_numbers)

### Project Structure

```
add_numbers/
├── Cargo.toml
└── src
    └── lib.rs
```

### Configuration (Cargo.toml)

```toml
[package]
name = "add_numbers"
version = "0.1.0"
edition = "2024"

[lib]
crate-type = ["cdylib"] # Compiles into a dynamic library (.so on Linux)
```

### Source Code (src/lib.rs)

```rust
#[unsafe(no_mangle)]
pub extern "C" fn add_numbers(a: i32, b: i32) -> i32 {
    a + b
}
```

### Compilation Command

From inside your add_numbers/ Rust project folder, execute:

```bash
cargo build --release
```

**Output Library File:** `target/release/libadd_numbers.so`

### Spring Boot MathController

```java
package com.rust.example.demo;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;

@RestController
public class MathController {

    private static final MethodHandle rustAdd;

    static {
        // This looks for "libadd_numbers.so" on Linux
        System.loadLibrary("add_numbers");

        // Find the symbol and describe the function signature
        Linker linker = Linker.nativeLinker();
        SymbolLookup stdout = SymbolLookup.loaderLookup();
        MemorySegment symbol = stdout.find("add_numbers").orElseThrow();

        FunctionDescriptor descriptor = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
        rustAdd = linker.downcallHandle(symbol, descriptor);
    }

    @GetMapping("/add")
    public int add(@RequestParam int a, @RequestParam int b) {
        try {
            // Call the Rust function directly in-memory
            return (int) rustAdd.invokeExact(a, b);
        } catch (Throwable e) {
            throw new RuntimeException("Rust execution failed", e);
        }
    }
}
```

## 3. Linking & Execution via IntelliJ IDEA

### Copy the Library File

Drag and drop `libgreeting.so` from your Rust build directory (`~/greeting/target/release/libgreeting.so`) directly into the root folder of your IntelliJ Spring Boot project (the main directory holding `pom.xml`).

### Add Native Environment VM Options

1. Open Run / Debug Configurations for your Spring App in IntelliJ
2. Under Modify options, select Add VM options
3. Add this exact string:

```
-Djava.library.path=. --enable-native-access=ALL-UNNAMED
```

### Launch

Click the green Run button.

## Verifying the Execution

Execute a request via your browser or a terminal instance:

```bash
curl "http://localhost:8080/greet?name=Ivan"
```

**Expected Response Output:**

```
Hello, Ivan! This message was generated directly in Rust.
```

Execute a request via your browser or a terminal instance:

```bash
curl "http://localhost:8080/add?a=2&b=2"
```

**Expected Response Output:**

```
4
```