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
        // This will look for "libgreeting.so"
        System.loadLibrary("greeting");

        Linker linker = Linker.nativeLinker();
        SymbolLookup lookup = SymbolLookup.loaderLookup();

        // Map greet_user function
        MemorySegment greetSymbol = lookup.find("greet_user").orElseThrow();
        FunctionDescriptor greetDesc = FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS);
        rustGreet = linker.downcallHandle(greetSymbol, greetDesc);

        // Map free_rust_string function
        MemorySegment freeSymbol = lookup.find("free_rust_string").orElseThrow();
        FunctionDescriptor freeDesc = FunctionDescriptor.ofVoid(ValueLayout.ADDRESS);
        rustFree = linker.downcallHandle(freeSymbol, freeDesc);
    }

    @GetMapping("/greet")
    public String greet(@RequestParam(defaultValue = "Developer") String name) {
        // Create an Arena to manage the request-scoped off-heap memory lifecycle
        try (Arena arena = Arena.ofConfined()) {

            // 1. Allocate off-heap native memory and write the Java String as a null-terminated UTF-8 string
            MemorySegment nativeName = arena.allocateFrom(name);

            // 2. Invoke the Rust function passing the native pointer
            MemorySegment nativeResultPointer = (MemorySegment) rustGreet.invokeExact(nativeName);

            if (nativeResultPointer.equals(MemorySegment.NULL)) {
                return "Error processing string in native execution environment.";
            }

            // 3. Interpret the returned pointer address as a Java string
            String javaResponse = nativeResultPointer.reinterpret(Long.MAX_VALUE).getString(0);

            // 4. Free the pointer allocation inside Rust's memory manager to avoid leaks
            rustFree.invokeExact(nativeResultPointer);

            return javaResponse;

        } catch (Throwable e) {
            throw new RuntimeException("Native communication failure", e);
        }
    }
}