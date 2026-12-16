#!/bin/sh
# Builds the 3D viewer the app shows model files in: three.js and its loaders in one small script, plus the Draco decoder for
# compressed glTF. Run from tools/viewer3d: npm ci && sh build.sh. The output is committed, so the app build needs no Node.
set -e
OUT=../../app/src/main/assets/viewer3d
mkdir -p "$OUT/draco"
npx esbuild entry.js --bundle --minify --format=iife --target=es2019,chrome80 --legal-comments=none --outfile="$OUT/viewer.js"
cp node_modules/three/examples/jsm/libs/draco/gltf/draco_decoder.wasm node_modules/three/examples/jsm/libs/draco/gltf/draco_wasm_wrapper.js "$OUT/draco/"
{
  echo "The 3D viewer uses these open source parts:"
  echo
  echo "three.js $(node -p "require('./node_modules/three/package.json').version") (MIT License)"
  cat node_modules/three/LICENSE
  echo
  echo "Draco decoder (Apache License 2.0), https://github.com/google/draco"
  echo "meshoptimizer decoder (MIT License), Copyright (C) 2016-2022 Arseny Kapoulkine, https://github.com/zeux/meshoptimizer"
  echo "fflate 0.8.2 (MIT License), by Arjun Barrett, https://github.com/101arrowz/fflate"
  echo "Chevrotain 9.0.1 (Apache License 2.0), https://github.com/chevrotain/chevrotain"
} > "$OUT/THIRD_PARTY.txt"
ls -l "$OUT" "$OUT/draco"
