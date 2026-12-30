#!/usr/bin/env bash
# パーティクルの動きを確かめる実験を、Unity のバッチモードで走らせる（tools/unity-probe/README.md）。
# 使い方: tools/unity-probe/run-particles.sh [名前の頭]   例: tools/unity-probe/run-particles.sh pa12
#         tools/unity-probe/run-particles.sh playmode   （物体の出し入れをプレイモードで確かめる）
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
project="$root/build/unity-particle-probe"
out="$root/build/unity-particle-probe-results"
unity="${UNITY:-C:/Program Files/Unity/Hub/Editor/2022.3.22f1/Editor/Unity.exe}"
win() { if command -v cygpath > /dev/null; then cygpath -m "$1"; else echo "$1"; fi; }

mkdir -p "$project/Assets/Probe/Editor" "$project/Packages"
cp "$here/ParticlePlayModeRunner.cs" "$project/Assets/Probe/"
cp "$here/ParticleProbe.cs" "$here/ParticlePlayModeProbe.cs" "$project/Assets/Probe/Editor/"
# Unity に付いてくるモジュールだけにして、パッケージを取りに行かせない。同じなら書き直さない（書き直すと入れ直してコンパイルし直す）
manifest='{
  "dependencies": {
    "com.unity.modules.particlesystem": "1.0.0",
    "com.unity.modules.physics": "1.0.0"
  }
}'
if [ "$(cat "$project/Packages/manifest.json" 2>/dev/null)" != "$manifest" ]; then printf '%s\n' "$manifest" > "$project/Packages/manifest.json"; fi
rm -rf "$out"
mkdir -p "$out"
if [ "${1:-}" = "playmode" ]; then
  # プレイモードに入るので -quit は付けない（終わったら ParticlePlayModeProbe が閉じる）。止まったままにならないよう 10 分で切る
  timeout 600 "$unity" -batchmode -nographics -projectPath "$(win "$project")" -executeMethod ParticlePlayModeProbe.Run -probeOut "$(win "$out")" -logFile "$(win "$root/build/unity-particle-probe.log")" || true
else
  args=(-batchmode -nographics -quit -projectPath "$(win "$project")" -executeMethod ParticleProbe.Run -probeOut "$(win "$out")" -logFile "$(win "$root/build/unity-particle-probe.log")")
  if [ $# -gt 0 ]; then args+=(-probeOnly "$1"); fi
  timeout 600 "$unity" "${args[@]}" || true
fi
ls "$out" | wc -l
