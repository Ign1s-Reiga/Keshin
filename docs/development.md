# 開発

Keshin を組み立てたり、手を入れたりする人向けの説明です。遊び方は [README](../README.md) を見てください。

## 構成

| フォルダ | 中身 | Minecraft に依存するか |
| --- | --- | --- |
| `core/` | Mod の処理の大部分（Kotlin）。`.keshin` の読み込みと検査、スキニング、モーションと姿勢、ギミックの再生、揺れもの（PhysBone・VRM）、コンストレイント、描き方、身長、ミラーとカメラの計算、メニュー、P2P（暗号化・穴あけ・STUN）など | しない |
| `mod/` | NeoForge 26.2 の Mod（Kotlin。Mixin だけ Java）。`core` を jar に同梱する | する |
| `converter/Keshin.Format/` | `.keshin` の書き出しと検査（C#、.NET Standard 2.1）。変換ツールと Unity アドオンが使う | しない |
| `converter/Keshin.Cli/` | 変換ツールのコマンド（.NET 10） | しない |
| `converter/Keshin.Unity/` | Unity アドオン ConvertVRCAtoKeshin | しない |
| `converter/Keshin.Format.Tests/` | C# のテスト | しない |
| `samples/` | テスト用の小さな `.keshin` | — |
| `tools/textures/` | テクスチャを作り直すスクリプト（Python + Pillow） | — |
| `tools/motions/` | 組み込みのモーションを作るスクリプト（Python） | — |
| `tools/unity-addon/` | Unity アドオンを `.unitypackage` にするスクリプト（Python） | — |
| `tools/unity-export/` | Unity の PhysBone とコンストレイントを JSON に書くエディタースクリプト（変換ツールの `--springs`・`--constraints` で読む） | — |
| `tools/unity-probe/` | Unity の Animator の動きを確かめる実験（Unity のバッチモードで走らせ、結果を `core` のテストが Mod の再生と比べる） | — |

Mod の処理はできるだけ `core` に寄せてあり、`core` はテストで動きを確かめています。

## 必要なもの

- JDK 25（Gradle を動かす JDK があれば、組み立てに使う JDK 25 は Gradle の foojay プラグインが自動で用意します）
- .NET 10 SDK（変換ツールと Unity アドオン）
- Python 3 と Pillow（テクスチャとモーションを作り直すとき）

## よく使うコマンド

```sh
# core のテスト
./gradlew :core:test

# 開発用のクライアントとサーバー（開発用の起動でだけ JEI も入る）
./gradlew :mod:runClient
./gradlew :mod:runServer

# Mod の jar（mod/build/libs/keshin-<版>.jar）
./gradlew :mod:build

# 変換ツールのテスト
dotnet test converter/Keshin.slnx

# Unity アドオン（build/unity-addon/ConvertVRCAtoKeshin-<版>.unitypackage）
python3 tools/unity-addon/build_package.py
```

開発用のクライアントでは、`mod/run/keshin/avatars/` に置いた `.keshin` がアバター選択画面に並びます。

## 自動のテストとリリース

GitHub Actions で次のものを走らせます（`.github/workflows/`）。

- `ci.yml`: プルリクエストと main への push で、`core` のテスト、Mod の jar の組み立て、変換ツールのテスト、Unity アドオンの `.unitypackage` の組み立て
- `release.yml`: 版のタグ（`v1.2.3`、プレリリースは `v1.2.3-beta.1` のように `-` を付ける）を push すると、Mod の jar・Unity アドオン・変換ツール（Windows・Linux・macOS 向けの、.NET を同梱した 1 つのファイル）と、それぞれの SHA-256 を並べた `SHA256SUMS.txt` を組み立てて、そのタグの下書きのリリースに付ける

版の番号は [セマンティック バージョニング](https://semver.org/lang/ja/) に従い、Mod・Unity アドオン・変換ツールで 1 つの番号を使います。
版は `gradle.properties` の `mod_version` と `converter/Keshin.Unity/package.json` の `version` に書き、タグの版と違えば `release.yml` は止まります。

### リリースの手順

リリースの作者がリポジトリの持ち主になるよう、下書きは持ち主が自分のアカウントで作り、`release.yml` はファイルを付けるだけにしています（`release.yml` で作ると、作者が github-actions になるため）。

1. 版を上げるプルリクエスト（`chore: release 1.2.3`）を出してマージする。版が今の版のままなら要らない
2. main で署名付きのタグを付けて push し、すぐに下書きを作る。説明は GitHub が自動で作るもの（前の正式な版から、マージしたプルリクエストを並べる）で、プレリリースのときは `--prerelease` を足す

    ```sh
    git switch main && git pull --ff-only
    git tag -s v1.2.3 -m v1.2.3
    git push origin v1.2.3
    since=$(git describe --tags --abbrev=0 --exclude '*-*' v1.2.3^ 2>/dev/null)
    gh release create v1.2.3 --draft --verify-tag --title v1.2.3 --generate-notes ${since:+--notes-start-tag "$since"}
    ```

3. `release.yml` が下書きにファイルを付け終えたら、下書きを見て公開する（`gh release edit v1.2.3 --draft=false`）

前の正式な版が無いときは、GitHub は前のリリース（プレリリースも数える）から説明を作ります。

## 手元のアバターで確かめる道具

`core/src/tools` にあるものは、テストではなく、手元の `.keshin` で絵や数字を書き出す道具です。ふだんのテストと CI では走りません。

- `FirstPersonArmSheets`: 一人称の腕・全身の姿勢・揺れものの揺れ方などの絵
- `CheckFile`: 読めるかどうかと中身の数、ギミック・揺れもの・コンストレイント・モーションを流したときの結果
- `ConvertedShaderCheck`: 変換シェーダーの書き換えの結果

`./gradlew :core:tools --tests "*CheckFile*" -Dkeshin.check=<.keshin のパス>` のように走らせ、渡したものに合う道具だけが動きます。出力先などの設定は、それぞれの説明にあります。

## 試し用の NPC

ActionMenu の「試し用の NPC」から、`avatars` フォルダのアバターを着せた NPC を目の前に出せます。自分の画面にだけいて、サーバーやほかの人には送りません。ひとりで揺れものを掴む・手が当たるといった動きを試すためのものです。

この項目は、開発用のクライアント（`./gradlew :mod:runClient`）ではいつも出ます。配った Mod では、クライアント設定の `debug.testNpc` を `true` にしたときだけ出ます。

## Minecraft 26.2 で場所が変わった API

前の版から場所や名前が変わったもので、Mod が使っているものです。2026-12-31 に 26.2 と NeoForge 26.2.0.95 のソースで確かめました。

- 開いている画面は `Minecraft` から `Gui` へ移り、`gui.screen()` で取る。アクションバーは `gui.hud.setOverlayMessage`
- ActionMenu を開いている間は、`CalculatePlayerTurnEvent` でマウスの感度を -1/3 にして視点を止める。回転量の係数は (感度 × 0.6 + 0.2)³ × 8 なので、ほぼ 0 になる
- 26.1 で `GuiGraphics` は `GuiGraphicsExtractor` に、`drawString` は `text` になった。`blit`・`centeredText`・`pose()` はそのまま
- クライアント宛てのパケットは、型と形式だけを `playToClient` で登録し、処理は `RegisterClientPayloadHandlersEvent` で付ける
- 相手が通信路を持っているかは `hasChannel`（NeoForge の `ICommonPacketListener`）で見る

## テクスチャ

`python3 tools/textures/gen_textures.py` で作り直せます。ドット絵は文字のグリッドで書いてあるので、色や形はスクリプトを直します。スタンプの絵は `tools/textures/fluent-emoji/` の Fluent Emoji を縮めたものです。

| ファイル（`mod/src/main/resources/assets/keshin/` の下） | 用途 |
| --- | --- |
| `textures/block/mirror_button_{off,lq,hq}.png` | ミラーボタン（上の LED がモードの色） |
| `textures/item/pen.png`・`pen_ink.png` | ペン（`pen_ink.png` はキャップとインクで、染めた色を掛ける） |
| `textures/item/eraser.png` | 消しゴム |
| `textures/misc/pen_line.png`・`pen_dot.png`・`eraser_ring.png` | ペンの線、ペンで描く点の印、消しゴムの範囲の印 |
| `textures/item/wall_mirror_{small,large}.png` | 壁ミラー |
| `textures/gui/action_menu/ring.png` | ActionMenu のリング |
| `textures/gui/action_menu/sector_{1..12}.png` | カーソルが指している区画のハイライト（項目数ごとに幅が違う） |
| `textures/gui/action_menu/cursor.png` | ActionMenu のカーソルの点 |
| `textures/gui/action_menu/icon_*.png` | ActionMenu のアイコン |
| `textures/gui/action_menu/on.png` | オンになっているトグルの印 |
| `textures/stamp/*.png` | スタンプの絵 |
| `keshin_logo.png` | Mod 一覧のロゴ |

## コミット

コミットメッセージは英語で、[Conventional Commits](https://www.conventionalcommits.org/) に従います。作業（機能・修正など）ごとにコミットを分けます。

## 設計の記録について

コードのコメントにある「設計書」は作者の手元の設計の記録で、このリポジトリには入っていません。
