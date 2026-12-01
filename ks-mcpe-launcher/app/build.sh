#!/usr/bin/env bash
set -euo pipefail

# Build entry point for the KS MCPL start UI app.
# Builds directly from the checked-in tree under app/source.

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"

exec "$SCRIPT_DIR/source/build.sh" "$@"
