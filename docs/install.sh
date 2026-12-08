#!/usr/bin/env sh
set -eu

REPO="k-wrk/Konvey"
INSTALL_DIR="${KONVEY_INSTALL_DIR:-$HOME/.local/bin}"
VERSION="${KONVEY_VERSION:-latest}"

OS=$(uname -s | tr '[:upper:]' '[:lower:]')
ARCH=$(uname -m)

case "$OS" in
  darwin) OS="darwin" ;;
  linux)  OS="linux" ;;
  *)
    echo "Error: Unsupported OS '$OS'." >&2
    exit 1
    ;;
esac

case "$ARCH" in
  arm64|aarch64) ARCH="arm64" ;;
  x86_64|amd64)  ARCH="x64" ;;
  *)
    echo "Error: Unsupported architecture '$ARCH'." >&2
    exit 1
    ;;
esac

if [ "$VERSION" = "latest" ]; then
  VERSION=$(curl -fsSL "https://api.github.com/repos/$REPO/releases/latest" \
    | sed -n 's/.*"tag_name"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' \
    | head -n 1)
  if [ -z "$VERSION" ]; then
    echo "Error: Could not resolve latest Konvey release from GitHub." >&2
    exit 1
  fi
fi

ASSET="konvey-${OS}-${ARCH}.tar.gz"
BASE_URL="https://github.com/$REPO/releases/download/$VERSION"
TMPDIR=$(mktemp -d)
trap 'rm -rf "$TMPDIR"' EXIT

echo "Downloading Konvey $VERSION ($OS/$ARCH)..."
curl -fsSL "$BASE_URL/$ASSET" -o "$TMPDIR/$ASSET"
curl -fsSL "$BASE_URL/checksums.txt" -o "$TMPDIR/checksums.txt"

EXPECTED=$(awk -v file="$ASSET" '$2 == file || $2 == "*"file { print $1; exit }' "$TMPDIR/checksums.txt")
if [ -z "$EXPECTED" ]; then
  echo "Error: Checksum for $ASSET not found in checksums.txt." >&2
  exit 1
fi

if command -v sha256sum >/dev/null 2>&1; then
  ACTUAL=$(sha256sum "$TMPDIR/$ASSET" | awk '{ print $1 }')
elif command -v shasum >/dev/null 2>&1; then
  ACTUAL=$(shasum -a 256 "$TMPDIR/$ASSET" | awk '{ print $1 }')
else
  echo "Error: Neither sha256sum nor shasum found to verify download." >&2
  exit 1
fi

if [ "$ACTUAL" != "$EXPECTED" ]; then
  echo "Error: SHA-256 mismatch for $ASSET (expected $EXPECTED, got $ACTUAL)." >&2
  exit 1
fi

tar -xzf "$TMPDIR/$ASSET" -C "$TMPDIR"
mkdir -p "$INSTALL_DIR"
mv "$TMPDIR/konvey" "$INSTALL_DIR/konvey"
chmod +x "$INSTALL_DIR/konvey"

echo ""
echo "✓ Konvey $VERSION installed to $INSTALL_DIR/konvey"

case ":$PATH:" in
  *":$INSTALL_DIR:"*)
    echo "✓ Run 'konvey --help' to get started."
    ;;
  *)
    echo ""
    echo "Add $INSTALL_DIR to your PATH (e.g. ~/.zshrc or ~/.bashrc):"
    echo "  export PATH=\"$INSTALL_DIR:\$PATH\""
    ;;
esac

echo ""
echo "Optional — enable shell autocomplete:"
echo "  source <(konvey completion zsh)   # or bash"
