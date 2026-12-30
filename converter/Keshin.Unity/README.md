# ConvertVRCAtoKeshin

VRChat 向けのアバターを、Minecraft の Mod「[Keshin](https://github.com/Ign1s-Reiga/Keshin)」のアバター（`.keshin`）に書き出す Unity のエディター拡張です。

## 必要なもの

- Unity 2022.3
- Humanoid の Avatar を設定した Animator が、アバターの根にあること
- VRChat の Avatars SDK（表情メニュー・FX レイヤーのギミック・PhysBone を読むため。SDK の無いプロジェクトでは、これらを書き出しません）
- lilToon（シェーダーを変換するときだけ。プロジェクトに入っているものを読みます）

Modular Avatar などの組み立て（NDMF）を使うアバターは、組み立てたあとの姿で書き出します。

## 入れ方

1. Unity のメニュー「Assets / Import Package / Custom Package...」で、この `.unitypackage` を選びます（ファイルを Project の窓へドラッグしてもかまいません）
2. `Assets/ConvertVRCAtoKeshin/` に入ります。新しい版も同じ手順で上書きします

## 書き出し方

1. アバターをシーンに置き、メニュー「ConvertVRCAtoKeshin / 書き出し」を開きます。アバターを選んでから開くと、そのアバターが入ります
2. 窓の項目を決めます

   | 項目 | 意味 |
   | --- | --- |
   | アバター | 書き出すアバター（シーンに置いたもの） |
   | 名前・作者 | ゲームのアバター選択画面に出る名前と作者 |
   | 身長をメッシュから求める・基準身長（m） | アバターを大きくしたり小さくしたりするときの基準。初期姿勢でのメッシュの高さを使うか、数で決めます |
   | テクスチャを PNG で書く | 外すと JPEG で書きます（透明度は別の PNG）。PNG は大きくなりますが劣化しません |
   | テクスチャのメモリの予算（MiB） | テクスチャを広げたときの合計の上限。超えると大きい画像から縮めます |
   | ギミックを入れる | FX レイヤー・表情メニューと、FX で出せる隠れた衣装 |
   | シェーダーを変換して入れる | lilToon のマテリアルを、ゲームでも同じ計算で描けるようにします。lilToon の著作権と許諾の表示を `.keshin` に入れます |
   | 上限を超えても聞かずに書き出す | ポリゴンなどが上限を超えたとき、確かめずに書き出します |
   | 利用規約の確認 | 元のアバター（とシェーダー）の利用規約で、このような使い方が認められていることを確かめたら入れます |
   | アバター自身のモーション | 立つ・歩く・走るなどの状態ごとのモーション。空の枠は Mod に同梱したモーションを使います |

3. 「書き出す…」を押して、保存先を選びます
4. できた `.keshin` を、ゲームのフォルダ（`.minecraft` など）の `keshin/avatars/` に置きます。ゲームでアバター選択画面（`K` キー）を開くと並びます

## 気をつけること

- 元のアバターの利用規約で、Minecraft で使ってよいか、ほかの人に見せてよいかを確かめてください。サーバーは初期設定では、利用規約を確かめた申告の無いアバターを、ほかの人に表示しません
- 「アバター自身のモーション」で選んだモーションは `.keshin` に入り、一緒に遊ぶ人にも届きます。モーションの利用規約も確かめてください。VRChat SDK のモーション（`proxy_` で始まるもの）は使えません
- 上限（ポリゴン 70,000 など）を超えたアバターは、上限を上げていないサーバーでは、ほかの人の画面に表示されません
- AudioSource の音は、書き出しのあいだだけ `Assets/KeshinAudioTemp/` にクリップを写して読み込み直し、読んだら消します（元のクリップの読み込みの設定は変えません）。音のクリップの利用規約も確かめてください

## コマンドから書き出す

Unity をバッチモードで起動して書き出せます。画素を読むのに描画を使うので、`-nographics` は付けません。

```sh
Unity -batchmode -quit -projectPath <プロジェクト> -executeMethod Keshin.Unity.BatchExport.Run \
  -keshinPrefab Assets/アバター.prefab -keshinOut アバター.keshin -keshinLicenseConfirmed -keshinAutoMotions
```

| 引数 | 意味 |
| --- | --- |
| `-keshinPrefab <Assets/...prefab>` | 書き出すアバターのプレハブ |
| `-keshinOut <出力.keshin>` | 出力先 |
| `-keshinName <名前>`・`-keshinAuthor <作者>` | 名前と作者 |
| `-keshinLicenseConfirmed` | 利用規約を確かめたと申告する |
| `-keshinHeight <m>` | 基準身長。省くとメッシュの高さ |
| `-keshinPng` | テクスチャを PNG で書く |
| `-keshinTextureMiB <MiB>` | テクスチャのメモリの予算 |
| `-keshinOverLimits` | 上限を超えても書き出す |
| `-keshinNoGimmick`・`-keshinNoShaders` | ギミックを入れない・シェーダーを変換しない |
| `-keshinAutoMotions` | アバターの Base レイヤーから、状態ごとのモーションを選ぶ |
| `-keshinMotionsFrom <Assets/...controller>` | 指定したアニメーターから、状態ごとのモーションを選ぶ |
| `-keshinMotion <状態>=<Assets/...anim>` | 状態ごとにモーションを差し替える（何度でも書けます。パスを空にすると枠を空けます） |

状態の名前は `idle`・`walk`・`run`・`crouchIdle`・`crouchWalk`・`jump`・`fall`・`sit`・`fly` です。

## もっと詳しく

書き出すものと、ゲームで再生しないものは [アバターの用意](https://github.com/Ign1s-Reiga/Keshin/blob/main/docs/avatars.md) にまとめています。不具合や要望は [Issues](https://github.com/Ign1s-Reiga/Keshin/issues) へどうぞ。

## ライセンス

[MIT ライセンス](LICENSE.md) です。
