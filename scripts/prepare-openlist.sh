#!/usr/bin/env sh
# Fetch the exact bundled ARM64 executable without tracking a 165 MiB binary in Git.
set -eu
cd "$(dirname "$0")/.."
target=app/src/main/jniLibs/arm64-v8a/libopenlist.so
archive_hash=6ffd22d4628f1f85aab09586dac83a57c905e95407e0f552207b48c5cd5126e7
binary_hash=563d31c3d56bf35ba51aa76b6146fafec8c03f404b76fcf52aa2a0b67dc99aae
digest() {
    if command -v sha256sum >/dev/null; then
        sha256sum "$1" | awk '{print $1}'
    else
        shasum -a 256 "$1" | awk '{print $1}'
    fi
}
if [ -z "${1:-}" ] && [ -f "$target" ] && [ "$(digest "$target")" = "$binary_hash" ]; then
    echo 'OpenList v4.2.10 verified'
    exit 0
fi
mkdir -p "$(dirname "$target")"
tmp=$(mktemp -d "$(dirname "$target")/.openlist.XXXXXX")
trap 'rm -rf "$tmp"' EXIT
archive=${1:-"$tmp/openlist.tar.gz"}
if [ "$#" -eq 0 ]; then
    curl --fail --location --retry 3 --proto '=https' --proto-redir '=https' \
        'https://github.com/OpenListTeam/OpenList/releases/download/v4.2.10/openlist-android-arm64.tar.gz' -o "$archive"
fi
[ "$(digest "$archive")" = "$archive_hash" ] || { echo 'Archive SHA-256 mismatch' >&2; exit 1; }
tar -xOzf "$archive" openlist > "$tmp/libopenlist.so"
[ "$(digest "$tmp/libopenlist.so")" = "$binary_hash" ] || { echo 'OpenList SHA-256 mismatch' >&2; exit 1; }
chmod 755 "$tmp/libopenlist.so"
mv "$tmp/libopenlist.so" "$target"
echo 'OpenList v4.2.10 ready'
