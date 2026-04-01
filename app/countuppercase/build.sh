#!/usr/bin/env bash

set -euo pipefail

script_dir=$(cd "$(dirname "$0")" && pwd)
src_dir="$script_dir/src/main/java"
build_dir="$script_dir/build"
classes_dir="$build_dir/classes"
jar_dir="$build_dir/jar"
jar_file="$jar_dir/countuppercase.jar"

rm -rf "$build_dir"
mkdir -p "$classes_dir" "$jar_dir"

mapfile -t sources < <(find "$src_dir" -name '*.java' | sort)

javac -d "$classes_dir" "${sources[@]}"

jar --create \
    --file "$jar_file" \
    --main-class countuppercase.Main \
    -C "$classes_dir" .

printf 'Created %s\n' "$jar_file"
