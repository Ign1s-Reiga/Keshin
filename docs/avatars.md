# アバターの用意

Keshin のアバターは `.keshin` というファイルです。元のアバターに合わせて、次のどちらかで作ります。

| 元のアバター | 使うもの |
| --- | --- |
| VRM（0.x・1.0）、glTF / GLB | [変換ツール](#変換ツールvrmgltf)（コマンドライン） |
| VRChat のアバター（Unity のプロジェクト） | [Unity アドオン ConvertVRCAtoKeshin](#unity-アドオンvrchat-のアバター) |

できた `.keshin` は、ゲームのフォルダ（`.minecraft` など）の `keshin/avatars/` に置きます。ゲームの中でアバター選択画面（`K` キー）を開くと並びます。

## 利用規約の確認

元のアバターの利用規約で、Minecraft で使ってよいか、ほかの人に見せてよいかを確かめてください。確かめたら、変換のときに「利用規約を確認した」と申告します（変換ツールは `--license-confirmed`、Unity アドオンは画面の申告）。サーバーは初期設定では、申告の無いアバターをほかの人に表示しません（サーバー設定の `requireLicenseConfirmed`）。

変換ツールは、VRM に書いてある利用条件（アバターとして使える人、商用、再配布など）を表示します。

## 変換ツール（VRM・glTF）

.NET 10 SDK が要ります。

```sh
# VRM（出力は入力と同じ場所の avatar.keshin）
dotnet run --project converter/Keshin.Cli -- avatar.vrm --license-confirmed

# glTF / GLB は、Humanoid の骨の対応表を渡す
dotnet run --project converter/Keshin.Cli -- avatar.glb --humanoid humanoid.json --license-confirmed
```

対応表は、Humanoid の骨の名前（VRM と同じ `hips`・`spine`・`head`・`leftUpperArm` など）から glTF のノードの名前への JSON です。

```json
{ "hips": "Hips", "spine": "Spine", "head": "Head", "leftUpperArm": "UpperArm_L" }
```

| オプション | 意味 |
| --- | --- |
| `-o`, `--output <出力.keshin>` | 出力先。省くと入力の拡張子を `.keshin` にしたもの |
| `--humanoid <対応表.json>` | Humanoid の骨の対応表。VRM なら省いてよい |
| `--springs <springs-unity.json>` | PhysBone とコライダーを Unity の値のまま書いた JSON（形は Unity アドオンが中で作るものと同じ）。VRChat のアバターは下の Unity アドオンで書き出せば揺れものも入るので、ふつうは要らない |
| `--constraints <constraints-unity.json>` | コンストレイントを Unity の値のまま書いた JSON（形は `--springs` と同じく Unity アドオンが中で作るもの） |
| `--name <表示名>` | 表示名。省くと VRM の名前、無ければ入力のファイル名 |
| `--author <作者>` | 作者。省くと VRM の作者 |
| `--license-confirmed` | 元のアバターの利用規約を確認したと申告する |
| `--height <m>` | 基準の身長。省くと初期姿勢でのメッシュの高さ |
| `--jpeg` | テクスチャをすべて JPEG にする（透明度は別の PNG）。省くと PNG |
| `--over-limits` | 上限を超えても書き出す（受け取る側で上限を上げないと読めない） |

VRM から取り込むものと、取り込まないもの:

- 取り込む: メッシュ、マテリアル（MToon の影のテクスチャと発光のテクスチャを含む）、Humanoid の骨、揺れもの（スプリングボーンとコライダー）、表情（シェイプキー）、コンストレイント（VRM 1.0 のロール・エイム・回転）、利用条件
- 取り込まない: 表情の色とテクスチャの変化、内向きのコライダーと平面のコライダー（もとの球とカプセルとして取り込む）、MToon のリムライト・マットキャップ・輪郭線・UV アニメーション

発光のテクスチャは、基本のテクスチャと同じ UV で読めるときだけ使います（MToon はいつも読めます）。読めないときは、テクスチャの無い発光で全体が光らないように、発光を入れずに知らせます。

VRM の表情は、ActionMenu の「表情」に喜び（Happy）・怒り（Angry）・悲しみ（Sad）・安らぎ（Relaxed）・驚き（Surprised）、カスタムの表情、まばたき（Blink）の順に並びます。まばたきの表情があるアバターは、4 秒ごとに自動でまばたきします（まばたきを止める決まりの表情の間は止まります）。口の形（あ・い・う・え・お）、視線、片目のまばたきは並べません。

## Unity アドオン（VRChat のアバター）

VRChat の Avatars SDK が入った Unity 2022.3 のプロジェクトで使います。

1. リリースはまだ無いので、`python3 tools/unity-addon/build_package.py` で `build/unity-addon/ConvertVRCAtoKeshin-<版>.unitypackage` を作ります（.NET 10 SDK が要ります）
2. Unity のプロジェクトに読み込みます。`Assets/ConvertVRCAtoKeshin/` に入ります
3. メニュー「ConvertVRCAtoKeshin / 書き出し」を開き、アバター・名前・作者・基準の身長・変換シェーダー・利用規約の申告・状態ごとのモーション・書き出し先を選んで書き出します

窓の項目とコマンドからの書き出し方は、`.unitypackage` に入る説明（`Assets/ConvertVRCAtoKeshin/README.md`。リポジトリでは [converter/Keshin.Unity/README.md](../converter/Keshin.Unity/README.md)）に書いています。

書き出すもの: メッシュとマテリアル、Humanoid の骨、表情メニューとパラメーター、FX レイヤーのギミック、PhysBone とコライダー、コンストレイント、音（AudioSource）、パーティクル（ParticleSystem）、lilToon のマテリアルを変換したシェーダー（選んだとき）、状態（立つ・歩く・走る・しゃがむ・跳ぶ・落ちる・座る）ごとの代表のモーション。

マテリアルの発光は、色と発光の画像を書き出します（lilToon は強さも掛けます）。画像の UV が基本の画像と違うときと、lilToon で範囲を絞るマスクがあるときは、全体が光らないように発光を入れずに知らせます。lilToon の点滅・グラデーション・2 つ目の発光は再現しません。

### 音

AudioSource は、Unity と同じく、持つ物体が表示されて部品が有効になったときに始めから鳴り、隠れるか無効になると止まります（Play On Awake）。FX のクリップで物体を出し入れしたり、AudioSource を有効・無効にしたりする音のギミックがそのまま鳴ります。

- 書き出すのは、音のクリップがあり、Play On Awake で、ミュートしておらず、物体が表示中か FX で出せて、部品が有効か FX で有効にできる AudioSource です。入れなかったものは、書き出しのときに理由ごとに知らせます
- 写すのは、音の大きさ・ピッチ・ループ・Spatial Blend・距離による小さくなり方（Logarithmic・Linear）・最小距離・最大距離です。Custom の小さくなり方は Logarithmic にし、ピッチは 0.5～2 に収めます（Minecraft で鳴らせる範囲）。VRChat の VRC Spatial Audio Source の設定は使いません
- 大きさは、Unity の決まりのとおり、聞く人（カメラ）までの距離で決めます。Spatial Blend が 0 の音は距離によらず、0 より大きい音は持つ物体の場所から聞こえます
- 音は IMA ADPCM の WAV にして入れます（1 チャンネル 44.1 kHz で 1 秒 約 22 KB）。場所から聞こえる音は 1 チャンネルにまとめます。クリップの読み込み方が Decompress On Load でなくても、元のアセットは変えずに読みます
- ほかのプレイヤーが画面の外にいても、そのアバターのギミックを進めて音を鳴らします（そのときは、プレイヤーの目の高さから鳴らします）
- Minecraft の音量の「プレイヤー」が掛かります。大きさと、同時に鳴らす数の上限は[クライアント設定](configuration.md#クライアント設定)で変えられます

### パーティクル

ParticleSystem は、Unity と同じく、持つ物体が表示されたときに始めから再生し、隠れると粒をすべて消して止まります（Play On Awake）。FX のクリップで物体を出し入れしたり、
Emission や ParticleSystemRenderer を有効・無効にしたりするパーティクルのギミックがそのまま動きます。粒の出方と動き方は、Unity 2022.3 で確かめた動きをなぞります（[tools/unity-probe](../tools/unity-probe/README.md)）。

- 書き出すのは、Play On Awake で、物体が表示中か FX で出せて、ParticleSystemRenderer と Emission が有効か FX で有効にできる ParticleSystem です。入れなかったものは、書き出しのときに理由ごとに知らせます
- 写すのは、メイン（Duration・Looping・Start Delay・Start Lifetime・Start Speed・Start Size・Start Color・Gravity Modifier・Simulation Space・Simulation Speed・Scaling Mode・Max Particles）、
  Emission（Rate over Time とバースト）、Shape（Cone・円錐の中・Sphere・Hemisphere・Box・箱の面・Circle と、その位置・回転・拡縮・厚み）、Color over Lifetime、Size over Lifetime、
  Renderer のマテリアルの画像・混ぜ方（足すか、透明度で混ぜるか）・色です。値が曲線のものは始めの値にします
- ほかのモジュール（Noise・Collision・Sub Emitters・Texture Sheet Animation・Trails・Velocity over Lifetime など）・開始の回転・Prewarm・形の Arc は写しません。書き出しのときに、使っていたものを知らせます
- 粒はカメラに向けた板で、光を受けずに描きます。Stretched Billboard や Mesh の描き方も板で描きます
- 粒はアバターを描いているあいだだけ動きます（画面の外にいるあいだは止まります。Unity が見えないパーティクルを止めるのと同じ）。一人称では自分のパーティクルは出ません（鏡・前から見る視点・VRChat 風カメラには映ります）
- アバター 1 体が同時に出しておく粒の数の上限は[クライアント設定](configuration.md#クライアント設定)で変えられます

## ギミックで再生しないもの

FX レイヤーの状態機械は、サブステートマシン、入口と出口、遷移の割り込み、終了時刻、オフセット、速さのパラメーター、トリガー型のパラメーター、
表情のパラメーターと FX で型が違うときの変換、ブレンドツリー（1 次元・2 次元・ダイレクト、入れ子も）まで、Unity で確かめた動きで再生します
（[tools/unity-probe](../tools/unity-probe/README.md)）。次のものは再生しません。

- 加算のレイヤーの回転（位置・拡縮・シェイプキーなどは足します）
- パラメーター駆動（VRCAvatarParameterDriver）と同期レイヤー。トリガー型のパラメーターは遷移で使われると戻りますが、いまはトリガーを動かすものがありません
- Base・Gesture・Action レイヤー（体の動きは Mod のモーション。状態ごとの代表のモーションは取り込める）
- 状態のモーションの、向きや速さでの混ぜ合わせ（ブレンドツリー）と左右の反転
- パーティクルの Emission と描画の有効・無効のほかの欄（1 秒あたりの数など）を動かす曲線
- 音の大きさ・ピッチなど、AudioSource の有効・無効のほかの欄を動かす曲線
- ステートから音を鳴らすもの（VRC Animator Play Audio）と、Play On Awake の切れた AudioSource

## 上限

サーバーが決めた上限を超えるアバターは、ほかの人の画面に表示されません（サーバーは中身を見ないので、受け取った側が確かめます）。初期値は次のとおりで、[サーバー設定](configuration.md#サーバー設定) の `limits` で変えられます。

| 項目 | 初期値 |
| --- | --- |
| ファイルの大きさ | 100 MiB |
| ポリゴン（ギミックで出す衣装も含む） | 70,000 |
| メッシュ・マテリアル・テクスチャ | それぞれ 512 |
| テクスチャを展開したときのメモリ | 256 MiB |
| 揺れもの・コライダー | 512・256 |

変換ツールと Unity アドオンは、表情にもギミックにも使わないシェイプキーを書き出しません。最初の重みが 0 でないものは、その形をメッシュに焼き込んでから落とすので、見た目は変わりません。体の形を変えるシェイプキーが多いアバターでも、モデルの大きさを抑えられます。
