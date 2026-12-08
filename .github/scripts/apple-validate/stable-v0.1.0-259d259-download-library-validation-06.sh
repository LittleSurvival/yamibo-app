#!/usr/bin/env bash
set -euo pipefail
export LATENCY_BASE=2c9f5fd5b0c8b28eccd01b06ec9980d46d1bfe4c
export LATENCY_TAIL=1
bash "$(dirname "$0")/stable-v0.1.0-259d259-download-library-validation-03.sh"
