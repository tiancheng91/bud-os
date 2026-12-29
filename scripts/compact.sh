#!/usr/bin/env bash
# Build in an isolated module. Never change the developer's go.mod or module cache.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
mkdir -p out
work=$(mktemp -d "$root/out/compact.XXXXXX")
trap 'rm -rf "$work"' EXIT
cp -R agent "$work/"
ln -s "$root/config" "$root/courses" "$work/"
cd "$work/agent"
dep=github.com/kaptinlin/jsonschema
go mod download "$dep"
test "$(go list -m -f '{{.Version}}' "$dep")" = v0.9.10
src=$(go list -m -f '{{.Dir}}' "$dep")
cp -R "$src" ../jsonschema
chmod -R u+w ../jsonschema
patch --batch --fuzz=0 -d ../jsonschema -p1 < "$root/scripts/jsonschema-json.patch"
go mod edit -replace "$dep=../jsonschema"

# Build-time YAML validation stays on the host. Android reads only this JSON.
export BUD_PROFILE="$root/out/deepseek.json"
go run ./cmd/packprofile "$root/config/deepseek.yaml" "$BUD_PROFILE"
go test -tags=bud_compact -run '^TestAndroidProfile$' ./config
# Size-optimize the C compiler (SQLite and cgo glue), not Go or audio DSP.
export CGO_CFLAGS="${CGO_CFLAGS:--O2 -g} -Os"
"$@"
