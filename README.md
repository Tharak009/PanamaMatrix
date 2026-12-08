# PanamaMatrix

PanamaMatrix is a three-person Java internship project to build an off-heap quantitative pricing engine. The project starts with a scalar Monte Carlo baseline so the team can measure the effect of later changes to how Java stores and processes simulation data.

## Problem statement

Quantitative pricing can require many simulated paths and large volumes of intermediate data. Keeping those data in ordinary Java arrays can increase heap use. The team will measure the scalar, array-based implementation before evaluating whether off-heap storage and other optimizations improve performance.

## Project objectives

- Build a repeatable baseline for pricing calculations and compare later implementations against it.
- Evaluate off-heap float storage using Java's Foreign Function & Memory API.
- Use automated tests to check correctness and record the conditions and results of performance measurements.

## Technologies

| Status | Technologies |
| --- | --- |
| Day 1 | Java 25 LTS, Apache Maven, JUnit Jupiter 5, and Git |
| Planned | Project Panama's Foreign Function & Memory API, off-heap storage, scalar Monte Carlo simulation, Black–Scholes calculations, Vector API and SIMD, native C library integration, performance benchmarking, and Generational ZGC |

## Week 1 scope

1. Allocate a contiguous 2 GB block outside the Java heap using `MemorySegment` and safely write raw `float` values to it.
2. Implement a scalar Java array-based Monte Carlo pricing simulation and measure its baseline performance.

Day 1 establishes the shared Maven project, package layout, startup application, and one automated smoke test. The Week 1 memory and pricing implementations and the performance baseline are pending.

## Team responsibilities

| Member | Responsibilities |
| --- | --- |
| Member 1 | Off-heap allocation, `Arena` lifecycle, and float read/write operations |
| Member 2 | Scalar Monte Carlo pricing, financial input models, and algorithm tests |
| Member 3 | Project setup, automated memory testing, benchmarking, integration, and documentation |

## Project layout

```text
PanamaMatrix/
├── pom.xml
├── README.md
├── .gitignore
├── src/
│   ├── main/java/com/panamamatrix/
│   │   ├── Main.java
│   │   ├── memory/
│   │   ├── model/
│   │   ├── pricing/
│   │   └── benchmark/
│   └── test/java/com/panamamatrix/
│       ├── ApplicationTest.java
│       ├── memory/
│       ├── pricing/
│       └── benchmark/
├── docs/
└── reports/
```

| Path | Purpose |
| --- | --- |
| `pom.xml` | Maven project coordinates, Java release, plugins, and test dependency. |
| `README.md` | Project overview and contributor setup. |
| `.gitignore` | Keeps generated build output, local editor settings, and local environment files out of Git. |
| `src/` | Root for application and test sources. |
| `src/main/java/` | Maven's application source directory. |
| `src/main/java/com/panamamatrix/` | Base application package containing `Main.java`. |
| `memory/` | Application package for off-heap allocation, arena lifecycles, and float access. |
| `model/` | Application package for financial input and result types. |
| `pricing/` | Application package for pricing algorithms and calculation logic. |
| `benchmark/` | Application package for future benchmark entry points and measurement code. |
| `src/test/java/` | Maven's test source directory. |
| `src/test/java/com/panamamatrix/` | Base test package containing the application smoke test. |
| `src/test/java/com/panamamatrix/{memory,pricing,benchmark}/` | Test packages for memory behavior, pricing correctness, and benchmark support. |
| `docs/` | Design notes and developer documentation. |
| `reports/` | Results intended for review, including future performance reports. |
| `target/` | Generated classes, JAR, and Surefire test reports. Maven creates this directory when you build. |

The empty directories contain a `.gitkeep` file so they appear when contributors clone the repository.

## Prerequisites and Windows setup

- Install a 64-bit Java 25 **JDK**, which includes the `javac` compiler. Microsoft Build of OpenJDK 25 is one option. [Windows JDK installation guide](https://learn.microsoft.com/java/openjdk/install)
- Use Apache Maven 3.9.9 or a newer stable Maven 3 release. If Maven is missing, extract its binary ZIP and add its `bin` directory to your `Path`. [Apache Maven installation guide](https://maven.apache.org/install.html)
- Install Git for Windows if the `git` command is missing. [Git for Windows download](https://git-scm.com/install/windows)

Open PowerShell in the project root. If you already use another Java version, you can select JDK 25 for this terminal by assigning `JAVA_HOME` to the JDK installation folder and putting its `bin` directory first on `Path`. Replace the example location with your actual JDK folder.

```powershell
$env:JAVA_HOME = 'C:\path\to\jdk-25'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"

java -version
javac -version
mvn -version
git --version
```

Both `java` and `javac` should report version 25. Check the `Java version` line in `mvn -version` as well. Maven downloads build plugins and test libraries on the first build.

## Build and run

Run these commands from the directory containing `pom.xml`.

```powershell
mvn clean compile
mvn clean package
java -jar target/panamamatrix-0.1.0-SNAPSHOT.jar
```

`clean` clears any previous output in `target/`. `compile` turns the Java source into class files. `package` compiles the code, runs the tests, and creates the runnable JAR. The application prints the project banner, version, development phase, and initialization message.

## Unit testing

```powershell
mvn test
```

Maven Surefire discovers `ApplicationTest` and runs it with JUnit Jupiter. The test calls `Main.main` and checks the entire startup output. See `target/surefire-reports/` for the results.

## GitHub branch strategy

| Branch | Role |
| --- | --- |
| `main` | Verified project versions. |
| `develop` | Shared integration branch created from the approved foundation on `main`. |
| `feature/offheap-memory` | Member 1's branch, based on `develop`. |
| `feature/scalar-monte-carlo` | Member 2's branch, based on `develop`. |
| `feature/benchmark-integration` | Member 3's branch, based on `develop`. |

Publish `main` and `develop` from the approved foundation before starting feature branches. Open feature pull requests against `develop` and merge verified work from `develop` into `main`.

Once the repository is shared and `develop` is published, each teammate can clone it and create their branch. Replace `<repository-url>` with the project's GitHub URL and `<feature-branch>` with the branch from the table.

```powershell
git clone "<repository-url>" PanamaMatrix
cd PanamaMatrix
git switch -c "<feature-branch>" origin/develop
git push -u origin "<feature-branch>"
```

## Current development status

**Week 1, Day 1 — 8 December 2026.** The shared project structure, runnable startup application, smoke test, and contributor instructions are in place. Off-heap allocation, Monte Carlo pricing, and performance measurements are upcoming.
