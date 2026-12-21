#!/usr/bin/env bash
# Start a local LanguageTool on port 8010 (never online). Needs Docker.
set -euo pipefail
exec docker run --rm -p 127.0.0.1:8010:8010 \
  erikvl87/languagetool
