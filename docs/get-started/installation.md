# Installation

Konvey compiles into a **single standalone native binary** using **GraalVM Native Image** (no JVM required at runtime after building) and can also run as a standard JVM distribution.

---

## Prerequisites

- **SSH client** (`ssh` in your `PATH`, reusing `~/.ssh/config` and `ssh-agent`)
- **Java 25** or Gradle toolchain auto-provisioning (Gradle downloads GraalVM 25 automatically when running `just install`)
- **[just](https://github.com/casey/just)** *(optional — wraps `./gradlew` commands)*

---

## Quick Install (Recommended — macOS & Linux)

```bash
curl -fsSL https://raw.githubusercontent.com/k-wrk/Konvey/main/install.sh | sh
```

The installer detects your OS and architecture (`darwin-arm64`, `linux-x64`, `linux-arm64`), verifies the **SHA-256 checksum** from GitHub Releases, and installs `konvey` to `~/.local/bin/konvey` (override with `KONVEY_INSTALL_DIR`).

To upgrade later:

```bash
konvey upgrade
# or check without installing:
konvey upgrade --check
```

Enable shell autocomplete (Zsh or Bash):

```bash
source <(konvey completion zsh)
# or: source <(konvey completion bash)
```

Verify the installation:

```bash
konvey --version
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
