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
            // 3. Call the Rust function directly in-memory
            return (int) rustAdd.invokeExact(a, b);
        } catch (Throwable e) {
            throw new RuntimeException("Rust execution failed", e);
        }
    }
}
