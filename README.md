# B20 - High-Performance Matrix Computing under Memory Limits

A Java Swing lab that multiplies dense rectangular matrices with three algorithms (Standard reference, Column Packing within a scratch budget S, Strassen) and reports correctness, median runtime, scratch peak and an element-access estimate. Plain Java, no external libraries.

## Run the GUI

You need a JDK (the sources compile with `--release 8` or newer). From the repository root:

```bash
javac -d bin src/*.java
java -cp bin Main
```

The first command compiles everything into `bin/`, the second opens the Matrix Lab window.

Optional:

```bash
# Self-checks (seed determinism, element counts, correctness of all three algorithms)
java -cp bin SmallFixChecks

# Larger or smaller interface, size in pixels (the default follows the system font)
java -Dlab.uiFont=18 -cp bin Main
```

In VS Code you can also open `src/Main.java` and press Run.

## Getting Started

Welcome to the VS Code Java world. Here is a guideline to help you get started to write Java code in Visual Studio Code.

## Folder Structure

The workspace contains two folders by default, where:

- `src`: the folder to maintain sources
- `lib`: the folder to maintain dependencies

Meanwhile, the compiled output files will be generated in the `bin` folder by default.

> If you want to customize the folder structure, open `.vscode/settings.json` and update the related settings there.

## Dependency Management

The `JAVA PROJECTS` view allows you to manage your dependencies. More details can be found [here](https://github.com/microsoft/vscode-java-dependency#manage-dependencies).
