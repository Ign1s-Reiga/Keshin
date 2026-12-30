# Unity の Animator の動きを確かめる実験

ギミック（FX レイヤー）の再生を Unity と同じにするために、Unity の Animator がどう動くかを実際に走らせて記録します。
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
