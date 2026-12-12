# Native Integration Foundation

## Introduction

PanamaMatrix prices European call options in Java.
OptionParameters holds validated inputs; ScalarMonteCarloPricer simulates terminal prices and estimates premiums.
This guide introduces how Java could later call selected C functions through the Foreign Function and Memory (FFM) API.
It describes a foundation and plan; native integration is not implemented yet.

## Purpose of native integration

Native C functions may reuse established math routines or connect PanamaMatrix to an existing C library.
They may also help evaluate a measured performance need.
Calling C is not automatically faster: loading a library, crossing the Java-to-C boundary, and managing memory all cost time.
Any later implementation should solve a clear need and be checked against the existing Java calculation.
Java remains responsible for the application and scalar pricing implementation.

## Basic FFM API overview

Java's FFM API, in java.lang.foreign, calls functions and accesses memory outside the Java runtime.
Its pieces work together: find the native function, describe its signature, prepare the call, and manage shared memory.

- **Linker:** Uses the platform calling convention to prepare a Java-callable handle for a C function.
- **SymbolLookup:** Finds an exported function name, called a symbol, in a native library.
- **FunctionDescriptor:** Describes the C function's parameter and return types; Java's description must match C.
- **Arena:** Controls how long native memory allocated for an operation remains available.
- **MemorySegment:** Represents a memory region that Java and C may use to exchange data.

A function using only primitive arguments and return values may not need a MemorySegment for its result.
These terms are concepts for later work; this guide does not implement or call them.

## High-level Java-to-C workflow

Java-to-C communication means Java asks a compiled C function to do work, then uses its result or output data.

Java application → Load native C library → Locate C function → Call native function → Receive result in Java

The FFM pieces connect to the workflow in these steps:

1. **Load:** Make the platform-specific native library available to the Java process.
2. **Locate:** Use SymbolLookup to find the function's exported name in the library.
3. **Describe:** Give the Linker a FunctionDescriptor matching the C return and parameter types.
4. **Prepare:** The Linker creates a Java-callable handle; use an Arena and MemorySegment if memory crosses the boundary.
5. **Call and receive:** Java invokes the handle with matching arguments and uses the return value or output data.

Java and C must agree on the function name, signature, data representation, and memory lifetime.
A mismatch can cause incorrect results or unsafe memory access.

## What we plan to implement in later days

The attached Week 2 task document assigns Member 2 to native C integration and suggests this day-by-day plan.
It explicitly describes its allocation as recommended, not a verified verbatim extraction of the original roadmap.
Treat the schedule below as planning reference; all work after today's foundation remains future work.

### Day 1 - Foundation and Linker API learning
- Reference plan: learn the Linker API and document the integration architecture.
- Today's scope: explain the concepts and flow only; no C code, Java bridge, library, or native call.
### Day 2 - Write C functions
- Planned: implement small math functions such as addition, multiplication, or call payoff.
- Keep inputs, outputs, and expected results simple enough to check directly.
### Day 3 - Compile a shared library
- Planned: compile the C source into a shared library for the target operating system.
- Record the build command, library name, and output location.
### Day 4 - Connect C to Java
- Planned: load the library, find exported symbols, and create callable FFM handles.
- Match each FunctionDescriptor to its C function signature; this guide adds no calls.
### Day 5 - Test native integration
- Planned: compare native results with equivalent Java calculations.
- Test ordinary and boundary values, invalid inputs, and memory handling as applicable.
### Day 6 - Fix native issues
- Planned: fix problems found in library loading, signatures, results, or memory lifetimes.
- Re-run relevant tests and keep the Java reference behavior available.
### Day 7 - Final testing
- Planned: run final native tests and confirm Java and C results meet defined expectations.
- Document supported platforms, build steps, actual test results, and known limitations.

The attached schedule is a reference; confirm scope and completion with the team mentor.
This foundation does not change scalar pricing or begin Member 1's Vector API work.
