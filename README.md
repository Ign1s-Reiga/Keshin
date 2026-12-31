# Keshin

[![CI](https://github.com/Ign1s-Reiga/Keshin/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Ign1s-Reiga/Keshin/actions/workflows/ci.yml) [![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

好きな 3D モデルを自分のアバターにして、Minecraft のマルチプレイで見せ合える NeoForge Mod です。VRChat のアバターなら、表情メニュー・ギミック・揺れもの（PhysBone）ごと持ち込めます。名前は「化身」から来ています。

> [!WARNING]
> 開発中です。ゲームの中でまだ確かめていない機能もあります。

## 特徴

- **好きなアバターを着る**: VRM（0.x・1.0）と glTF / GLB は変換ツールで、VRChat のアバターは Unity アドオンで `.keshin` にします
- **表情・エモート・ギミック**: VRChat の表情メニューと同じ並びのトグル・ボタン・つまみで、表情や衣装を切り替えます。VRM の表情も選べて、自動でまばたきします。ほかのプレイヤーにも同期します
- **揺れもの**: VRChat の PhysBone と VRM のスプリングボーンが動きます。PhysBone は掴んだり、ポーズを付けたりできます
- **アイテムを掴む**: 落ちているアイテムを VRChat のように掴んで動かし、投げたり、手元に引き寄せて拾ったりできます
- **身長の変更**
- **ミラー**: 壁に掛ける壁ミラー、自分だけに見えるパーソナルミラー、画面の隅に顔を映すフェイスミラー
- **VRChat 風のカメラ**
- **スタンプとステッカー**: 頭の上に出す絵文字と、ワールドに貼る自分の画像
- **ペンと消しゴム**: 空中に線を描いて、同じワールドのプレイヤーに見せます。ペンは染料で好きな色に染められます
- **見た目を選べる**: lilToon のマテリアルを変換したシェーダーか、Mod 独自のトゥーン調の描き方
- **Minecraft の動きに合わせた姿勢**: 歩く・走る・しゃがむ・泳ぐ・寝る・乗る・滑空する・物を使う・一人称の腕
- **P2P での受け渡し**: アバターの本体はプレイヤー同士で直接受け渡すので、サーバーの回線をほとんど使いません

## 動作環境

| | 版 |
| --- | --- |
| Minecraft | 26.2 |
| NeoForge | 26.2.0.88 以降 |
| [Kotlin for Forge](https://github.com/thedarkcolour/KotlinForForge) | 6.5 以降 |

サーバーとクライアントの両方に入れます。

## 導入

[Releases](https://github.com/Ign1s-Reiga/Keshin/releases) の `keshin-<版>.jar` を、Kotlin for Forge と一緒に、サーバーとクライアントの `mods` フォルダに入れます。
同じページに、Unity アドオン（`ConvertVRCAtoKeshin-<版>.unitypackage`）と変換ツール（`keshin-cli-<版>-<OS>`。Windows・Linux・macOS 向け。.NET を入れなくても動きます）もあります。

最初のリリースを出すまでは、ソースから組み立てます（リリースのあとも、ソースから組み立てられます）。Gradle を動かす JDK があれば、組み立てに使う JDK 25 は自動で用意されます。

```sh
git clone https://github.com/Ign1s-Reiga/Keshin.git
cd Keshin
./gradlew :mod:build
```

できた `mod/build/libs/keshin-<版>.jar` を同じように入れます。

## 使い方

1. アバターを `.keshin` にします（[アバターの用意](docs/avatars.md)）
2. ゲームのフォルダの `keshin/avatars/` に置きます
3. ゲームの中で `K` キーを押してアバター選択画面を開き、着るアバターを選びます

| キー | 操作 |
| --- | --- |
| `R` | ActionMenu を開く・閉じる（アバター・身長・表情・エモート・ギミック・ミラー・カメラ・スタンプ・ステッカー・設定） |
| `K` | アバター選択画面を開く |
| `G` | 押している間、画面の真ん中の揺れものか落ちているアイテムを掴む（右クリックで、揺れものはポーズを付け、アイテムは拾う。アイテムはホイールで前後に動かし、離すと投げる） |

キーはゲームの操作設定で変えられます。

ペンを持って右クリックを押している間、目の前に線を描きます。消しゴムは右クリックを押している間に触れた線を消し、しゃがんで使うと自分の線をすべて消します。線は最後に描いてから 10 分で消えます（[サーバー設定](docs/configuration.md#サーバー設定) で変えられます）。

| アイテム | 作り方（作業台） |
| --- | --- |
| ペン | 羽根・イカスミ・アメジストの欠片（並べ方は問いません）。ペンと染料を並べると、線とペンの色が変わります |
| 消しゴム | 粘土玉・スライムボール・紙（並べ方は問いません） |
| 壁ミラー（1×2） | 続けて 2 段に「鉄塊・板ガラス・鉄塊」 |
| 壁ミラー（2×3） | 板ガラス 8 枚で鉄インゴットを囲む |
| ミラーボタン | 石 7 つで、上の真ん中にレッドストーン、真ん中にガラスを置く |

## プライバシー

アバターの受け渡しでつないだ相手には、自分の IP アドレスが伝わります。つなぐのは同じワールドの描画距離の範囲内にいる相手だけで、つなぐ相手を UUID で限ったり、P2P を切ったりもできます。詳しくは [設定とアバターの受け渡し](docs/configuration.md) を見てください。

## ドキュメント

- [アバターの用意](docs/avatars.md): 変換ツールと Unity アドオンの使い方、利用規約の確認、上限
- [設定とアバターの受け渡し](docs/configuration.md): クライアント設定・サーバー設定、P2P の仕組み
- [開発](docs/development.md): 構成、組み立て方、テスト

## 貢献

不具合の報告や提案は [Issues](https://github.com/Ign1s-Reiga/Keshin/issues) へどうぞ。プルリクエストも歓迎します。組み立て方とテストの走らせ方は [開発](docs/development.md) にあります。

## ライセンス

[MIT ライセンス](LICENSE) です。Unity アドオンの `.unitypackage` にも同じ文書（`converter/Keshin.Unity/LICENSE.md`）が入ります。

### サードパーティー

- スタンプの絵: Microsoft の [Fluent Emoji](https://github.com/microsoft/fluentui-emoji)（MIT ライセンス。文書は `tools/textures/fluent-emoji/LICENSE.txt` と、Mod に入る `mod/src/main/resources/assets/keshin/textures/stamp/fluent-emoji-LICENSE.txt`）
- ステッカーの表示に使う AVIF のデコーダー `org.glavo:avif`（MPL-2.0。Mod の jar に入る）
- `gradlew`・`gradlew.bat`・`gradle/wrapper/`: Gradle のもの（Apache License 2.0）
