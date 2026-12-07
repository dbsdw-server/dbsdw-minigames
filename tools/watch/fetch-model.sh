#!/bin/sh
# Downloads Jev-Style 0.8B Decision v3 (GGUF, Q4_K_M, Apache-2.0) at a pinned revision into $1 (default /model).
set -eu
DIR=${1:-/model}
REV=b8356a83beb560cf34cbe6f9a20c2076e1b532d3
BASE="https://huggingface.co/chaoliangUNSW/Jev-Style-0.8B-Decision-v3-GGUF/resolve/$REV"
mkdir -p "$DIR/tokenizer"
for f in jev_style_decision_gguf.py readout_config.json release_config.json manifest.json LICENSE NOTICE \
         tokenizer/tokenizer.json tokenizer/tokenizer_config.json Jev-Style-0.8B-Decision-v3-Q4_K_M.gguf; do
  if [ ! -s "$DIR/$f" ]; then
    echo "fetching $f"
    curl -fsSL -o "$DIR/$f.part" "$BASE/$f" && mv "$DIR/$f.part" "$DIR/$f"
  fi
done
echo "model ready in $DIR"
