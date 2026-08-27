#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="/home/alexander/Documents/Codex/plantvision"
export LABEL_STUDIO_BASE_DATA_DIR="$PROJECT_DIR/label-studio-data"
export LOCAL_FILES_SERVING_ENABLED=true
export LOCAL_FILES_DOCUMENT_ROOT="$PROJECT_DIR/dataset"
export LABEL_STUDIO_DISABLE_VERSION_CHECK=true

exec "$PROJECT_DIR/.venv-label-studio/bin/label-studio" start --port 8080
