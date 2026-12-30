#!/usr/bin/env bash
# Unity の Animator の動きを確かめる実験を、Unity のバッチモードで走らせる（tools/unity-probe/README.md）。
# 使い方: tools/unity-probe/run.sh [名前の頭]   例: tools/unity-probe/run.sh sm09
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
project="$root/build/unity-probe"
out="$root/build/unity-probe-results"
unity="${UNITY:-C:/Program Files/Unity/Hub/Editor/2022.3.22f1/Editor/Unity.exe}"
win() { if command -v cygpath > /dev/null; then cygpath -m "$1"; else echo "$1"; fi; }

mkdir -p "$project/Assets/Probe/Editor" "$project/Packages"
cp "$here/ProbeValues.cs" "$project/Assets/Probe/"
cp "$here/Probe.cs" "$here"/Scenarios*.cs "$project/Assets/Probe/Editor/"
# Unity アドオンが状態機械を開くところ（Probe.Routes が使う）
cp "$root/converter/Keshin.Unity/Editor/StateMachineRoutes.cs" "$project/Assets/Probe/Editor/"
# Unity に付いてくるモジュールだけにして、パッケージを取りに行かせない
printf '{\n  "dependencies": {\n    "com.unity.modules.animation": "1.0.0"\n  }\n}\n' > "$project/Packages/manifest.json"
rm -rf "$out"
mkdir -p "$out"
args=(-batchmode -nographics -quit -projectPath "$(win "$project")" -executeMethod Probe.Run -probeOut "$(win "$out")" -logFile "$(win "$root/build/unity-probe.log")")
if [ $# -gt 0 ]; then args+=(-probeOnly "$1"); fi
"$unity" "${args[@]}"
ls "$out" | wc -l
