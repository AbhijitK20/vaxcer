#!/bin/sh
# Installs the latest vaxcer CLI. Run the script again to update.
set -eu

fail() {
  echo "$1" >&2
  exit 1
}

cleanup() {
  # Restore the old version if the new one is not in place.
  if [ -d "$tmp/old" ] && [ ! -e "$root/cli" ]; then
    mv "$tmp/old" "$root/cli" || return
  fi
  rm -rf "$tmp"
}

main() {
  url="https://vaxcer.github.io/vaxcer/cli/vaxcer.tar"
  root="$HOME/.vaxcer"
  bin="$HOME/.local/bin"

  # Replace only a link that this script created.
  if [ -e "$bin/vaxcer" ] || [ -L "$bin/vaxcer" ]; then
    [ "$(readlink "$bin/vaxcer")" = "$root/cli/bin/vaxcer" ] ||
      fail "$bin/vaxcer already exists and does not belong to this installation. Move or remove it, then run the script again."
  fi

  mkdir -p "$root" "$bin"
  tmp=$(mktemp -d "$root/install.XXXXXX")
  trap cleanup EXIT

  curl -fsSL "$url" -o "$tmp/vaxcer.tar"
  tar -xf "$tmp/vaxcer.tar" -C "$tmp"
  [ -x "$tmp/vaxcer/bin/vaxcer" ] || fail "The downloaded archive does not contain the vaxcer CLI."

  # Keep the old version until the new one is in place.
  if [ -d "$root/cli" ]; then mv "$root/cli" "$tmp/old"; fi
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
