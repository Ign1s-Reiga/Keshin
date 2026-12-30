# Unity の Animator とパーティクルの動きを確かめる実験

ギミック（FX レイヤー）とパーティクルの再生を Unity と同じにするために、Unity の Animator と ParticleSystem がどう動くかを実際に走らせて記録します。
推測で作らないための道具で、記録した結果は `core` のテスト（`UnityStateMachineTest` など）が Mod の再生と 1 フレームずつ比べます。

## 走らせ方

Unity 2022.3（VRChat と同じ版）が要ります。場所が違うときは `UNITY` に Unity.exe の場所を入れます。

```sh
tools/unity-probe/run.sh        # すべて
tools/unity-probe/run.sh sm09   # 名前が sm09 で始まるものだけ
```

`build/unity-probe/` に実験用の Unity のプロジェクトを作り（Unity に付いてくるモジュールだけを使います）、
結果を `build/unity-probe-results/` に書きます。

- `<名前>.json`: フレームごとの値（`v`: 物体 P0, P1, … の値、`x`: 位置の x、`a`: 表示、`e`: 部品の有効、`m`: マテリアルの名前（MeshRenderer を付けたときだけ）、`q`・`s`: 回転と拡縮の x（回転と拡縮を記録するときだけ））、
  パラメーター（`p`）、レイヤーごとの状態（`l`）
- `<名前>.routes.txt`: Unity アドオンがその状態機械をどう 1 列に開くか（`StateMachineRoutes`）

## 中身

| ファイル | 中身 |
| --- | --- |
| `Probe.cs` | 組み立ての道具と、1 フレームずつ進めて記録するところ。0 番目のフレームは 0 秒の更新で、そのあとは 1/60 秒ずつ |
| `Scenarios.cs` | 状態機械（入口・出口・サブステートマシン・トリガー・割り込み・終了時刻・オフセット・速さ） |
| `ScenariosMore.cs` | 状態機械の続き、ブレンドツリー、レイヤーのマスクと加算合成 |
| `ScenariosBlend.cs` | ブレンドツリーの状態の長さ・入れ子・子の速さと周期のずれ・空の子・Write Defaults・長さに比例する切り替え時間 |
| `ScenariosLayers.cs` | マスク（Transform が無いもの・いちばん下のレイヤーのもの）、加算の回転と拡縮・Write Defaults・ブレンドツリー・表示とマテリアル・基準 |
| `ScenariosDiscrete.cs` | 表示・部品の有効・マテリアルが、切り替えの間とブレンドツリーでどこで変わるか。状態の長さに対する割合の切り替え時間と速さ |
| `ProbeValues.cs` | アニメーションに動かさせる値（物体ごとに 1 つ） |

状態は物体 P0 の値で見分けます（状態 A は 1、B は 2、…）。

## 記録を Mod のテストへ入れる

状態機械の結果は、フレームごとの値とトリガー（表示・有効・マテリアルを見るものはそれも）だけにまとめて `core/src/test/resources/unity-probe/state-machines.json` に入れています。
ブレンドツリーの結果は同じ形で `blend-trees.json` に、レイヤーの結果は位置・拡縮・表示・マテリアルも入れて `layers.json` に入れています。
実験を変えたら作り直し、テストで同じ組み立てを Mod の形で組んで比べます。

## パーティクル

```sh
tools/unity-probe/run-particles.sh          # すべて
tools/unity-probe/run-particles.sh pa12     # 名前が pa12 で始まるものだけ
tools/unity-probe/run-particles.sh playmode # 物体の出し入れ（プレイモード）
```

`build/unity-particle-probe/` に実験用のプロジェクトを作り、結果を `build/unity-particle-probe-results/` に書きます。
`ParticleProbe.cs` は編集モードで `ParticleSystem.Simulate` を決まった刻みで呼び、フレームごとに粒の数・再生の時刻と、
粒ごとの位置・速度・残りの一生・一生・大きさ・色を書きます（乱数の種は決めてあります）。
`ParticlePlayModeProbe.cs` と `ParticlePlayModeRunner.cs` は、物体を隠したり出し直したり、描画を切ったりしたときの動きをプレイモードで確かめます。

| 名前の頭 | 確かめること |
| --- | --- |
| `pa01`～`pa05`・`pa09`・`pa15`・`pa16`・`pa21`・`pa22` | 1 秒あたりの数で出す粒の数（開始の遅れ・1 回きり・上限・再生の速さ・出すのを止めたとき・輪の切れ目） |
| `pa04`・`pa18`・`pa23`～`pa25`・`pe01`～`pe04`・`pe06` | バースト（回数と間隔・輪ごと・確率・数の範囲） |
| `pa06`・`pa07`・`pa08`・`pa13` | 動き（重力）・大きさと色の変わり方・範囲の乱数 |
| `pa10`・`pa11`・`pe05`・`pe11`・`pc26`・`pc27` | 世界と物体の空間・拡縮の効き方・動く物体から出したときの場所・描いた板の大きさ |
| `pa12`・`pe07`～`pe10` | 生まれる場所の形（円錐・球・半球・箱・円と、その厚み・置き方） |
| `pb18`・`pb19`・`pa20` | 生まれた粒の年（フレームの途中で生まれた粒） |
| `pd01`・`playmode` | 物体を隠したとき・出し直したとき・描画を切ったとき |

確かめたことと、Mod のテストで比べる記録は `core/src/test/resources/unity-probe/particles.json` にまとめています。
