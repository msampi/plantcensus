#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="/home/alexander/Documents/Codex/plantvision"
export TORCH_HOME="$PROJECT_DIR/.torch-cache"
exec "$PROJECT_DIR/.venv-training/bin/python" "$PROJECT_DIR/src/train_ssdlite.py" --device cuda --epochs 30 --batch-size 2
