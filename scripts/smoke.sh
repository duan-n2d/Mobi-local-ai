#!/usr/bin/env bash
set -euo pipefail
python -m mobi_ai doctor
python -m mobi_ai models
python -m unittest discover -s tests -v
