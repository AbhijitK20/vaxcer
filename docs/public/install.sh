#!/bin/sh
# Installs the latest vaxcer CLI. Run the script again to update.
set -eu

main() {
  url="https://vaxcer.github.io/vaxcer/cli/vaxcer.tar"
  root="$HOME/.vaxcer"
  bin="$HOME/.local/bin"

  mkdir -p "$root" "$bin"
  tmp=$(mktemp -d "$root/install.XXXXXX")
  trap 'rm -rf "$tmp"' EXIT

  curl -fsSL "$url" -o "$tmp/vaxcer.tar"
  tar -xf "$tmp/vaxcer.tar" -C "$tmp"

  # Replace the old version only after the download and extraction succeed.
  rm -rf "$root/cli"
  mv "$tmp/vaxcer" "$root/cli"
  ln -sf "$root/cli/bin/vaxcer" "$bin/vaxcer"

  echo "Installed vaxcer to $bin/vaxcer"
  case ":$PATH:" in
    *":$bin:"*) ;;
    *) echo "Add $bin to your PATH." ;;
  esac
  command -v java >/dev/null 2>&1 || echo "Install JDK 25 before you run vaxcer."
}

# Call main last so that a partial download of this script does nothing.
main
