#!/usr/bin/env sh
# Entry point for scripts/generate-bible.clj.
#
# The script reads and writes repo-relative paths, and bb resolves
# scripts.lib.* through the repo-root bb.edn, so anchor the working directory
# to the repo root before handing off. That lets this be run from anywhere,
# not just the top of the tree.
set -eu

root=$(cd "$(dirname "$0")/.." && pwd)
cd "${root}"
exec bb "${root}/scripts/generate-bible.clj" "$@"
