#!/usr/bin/env bash
set -euo pipefail

# Build entry point for the current KS MCPE Launcher app.
# Builds directly from the checked-in decoded tree under app/source.

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"

exec "$SCRIPT_DIR/source/build.sh" "$@"
