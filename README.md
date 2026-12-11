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
| Week 1 | Project Panama's Foreign Function & Memory API, off-heap float storage, scalar Monte Carlo simulation, and performance benchmarking |
| Planned | Black–Scholes calculations, Vector API and SIMD, native C library integration, and Generational ZGC |

## Week 1 scope

1. Allocate a contiguous 2 GB block outside the Java heap using `MemorySegment` and safely write raw `float` values to it.
2. Implement a scalar Java array-based Monte Carlo pricing simulation and measure its baseline performance.

The shared Maven project includes a scalar European call pricer and automated tests for native float access and arena lifetime. Day 4 records the scalar baseline and verifies bulk float writes in the local integration candidate. Full-size 2 GiB verification is pending.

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
| `benchmark/` | Application package for the benchmark runner, sample workload, scalar baseline, and CSV export. |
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

### Run the scalar pricing benchmark

```powershell
mvn clean package
java -cp target/classes com.panamamatrix.benchmark.MonteCarloBenchmark
```

This command measures complete scalar European call pricing at 1,000, 10,000, 100,000, and 1,000,000 paths. It uses seed 42 with three warm-up and five measured rounds per count. It writes the [summary CSV](reports/week1-baseline.csv) and [raw trials CSV](reports/week1-baseline-trials.csv). To preserve the recorded baseline when reproducing it, add `--output-dir=target/reproduced-baseline`. The square-root sample can still be run with `java -cp target/classes com.panamamatrix.benchmark.BenchmarkDemo`. See the [scalar baseline report](docs/scalar-baseline.md).

## Unit testing

```powershell
mvn test
```

Maven Surefire runs the startup, pricing, benchmark, and memory tests with JUnit Jupiter. It skips the optional large-memory scaling test by default. See `target/surefire-reports/` for the results and [memory testing](docs/memory-testing.md) for the opt-in procedure.

## GitHub branch strategy

| Branch | Role |
| --- | --- |
| `main` | Stable, verified versions and the starting point for new individual branches. |
| `Member-A-Tharak` | Tharak's individual working branch. |
| `Member-B-Thilak` | Thilak's individual working branch. |
| `testing-integration` | Shared branch for combining teammates' changes, testing them together, and fixing integration issues. |
| Third teammate's branch | The third teammate creates an individual branch from `origin/main`. |

### Clone and select your branch

Clone the repository once. If you already have a checkout, open PowerShell in that project directory and start with `git fetch origin` in the relevant example below.

```powershell
git clone https://github.com/Tharak009/PanamaMatrix.git
cd PanamaMatrix
```

For an existing individual branch, use your branch name in the following commands. Run them in order and stop if a fast-forward fails.

```powershell
$branch = 'Member-B-Thilak'
git fetch origin
git switch $branch
git merge --ff-only "origin/$branch"
git merge --ff-only origin/main
git push origin $branch
```

A fast-forward advances your branch when its current commits are already included in the branch you are merging. If Git reports divergent history, review both histories and use a regular merge of the relevant remote branch to preserve both sets of commits. Resolve any conflicts and run `mvn clean verify` before pushing.

The third teammate can choose an individual branch name and replace `Member-C-YourName` in this example. The new branch starts at the verified version on `origin/main`.

```powershell
$branch = 'Member-C-YourName'
git fetch origin
git switch --no-track -c $branch origin/main
git push -u origin $branch
```

### Review and integrate changes

1. Push your individual branch and open a pull request with `testing-integration` as the base branch and your individual branch as the compare branch.
2. Review and merge the individual pull requests into `testing-integration`. Run `mvn clean verify` on the combined changes, fix any integration issues there, and run the verification again after fixes.
3. After the combined changes pass verification, open a pull request with `main` as the base and `testing-integration` as the compare branch. Review and merge the verified changes into `main`.

## Current development status

**Week 1, Day 4 — 11 December 2026.** The complete scalar pricing benchmark and its measured CSVs are ready for review. The local candidate verifies both bulk-write overloads with small allocations. The progressive opt-in run and full 2 GiB memory demonstration remain pending.
