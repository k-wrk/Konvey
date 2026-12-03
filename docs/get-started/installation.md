# Installation

Konvey compiles into a **single standalone native binary** using **GraalVM Native Image** (no JVM required at runtime after building) and can also run as a standard JVM distribution.

---

## Prerequisites

- **SSH client** (`ssh` in your `PATH`, reusing `~/.ssh/config` and `ssh-agent`)
- **Java 25** or Gradle toolchain auto-provisioning (Gradle downloads GraalVM 25 automatically when running `just install`)
- **[just](https://github.com/casey/just)** *(optional — wraps `./gradlew` commands)*

---

## Install via Homebrew (Recommended)

```bash
brew tap k-wrk/tap
brew install konvey
```

To upgrade later:

```bash
brew update && brew upgrade konvey
```

Verify the installation:

```bash
konvey --help
```

---

## Install from Source (Native Binary)

```bash
git clone https://github.com/k-wrk/konvey.git
cd konvey
just install
```

This compiles `build/native/nativeCompile/konvey` and copies it to `~/.local/bin/konvey`.

Ensure `~/.local/bin` is on your `PATH` (in `~/.zshrc` or `~/.bashrc`):

```bash
export PATH="$HOME/.local/bin:$PATH"
```

---

## Alternative: JVM Distribution

If you prefer not to run GraalVM Native Image compilation:

```bash
cd konvey
just build
# or directly:
./konvey --help
```

The `./konvey` launcher script automatically uses the native binary if present, or builds and runs the JVM distribution in `build/install/konvey/bin/konvey`.

---

## Uninstall

```bash
just uninstall
```
