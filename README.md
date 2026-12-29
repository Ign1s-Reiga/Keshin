# Keshin

好きな 3D モデル（glTF / GLB）を自分のアバターにして、Minecraft のマルチプレイで見せ合う NeoForge Mod。
ActionMenu、身長変更、ミラー、カメラ、物を掴む、ペン。VRChat 向けアバターは、表情メニューやギミックも Unity プロジェクトから取り込める。
名前は「化身」から。設計は「Keshin 設計書（NeoForge 26.2）」を参照。

## 構成

| フォルダ | 中身 | Minecraft 依存 |
| --- | --- | --- |
| `core/` | `.keshin` 形式の読み込みと検査、CPU スキニング、手続きアニメーション、体のエモート、ギミックの再生（状態遷移・曲線の補間）、テクスチャの縮小、分割転送、ハッシュ名の保管庫、身長換算、円形メニューの状態とつまみ、P2P（目録・断片の照合と割り振り・暗号化・穴あけ・STUN） | なし |
| `converter/` | 変換ツール（C#）。共通部分（.NET Standard 2.1）、glTF / VRM を読む CLI（.NET 10）、テスト。Gradle ではビルドせず `dotnet test converter/Keshin.slnx` で確かめる | なし |
| `mod/` | NeoForge 26.2 の Mod 本体（Kotlin）。`core` を jar に同梱する | あり |
| `tools/textures/` | テクスチャを作り直すスクリプト（Python + Pillow） | — |

Mod の処理はできるだけ `core` に寄せてあり、`core` はテストで動作を確かめている。

## 必要なもの

- JDK 25（Gradle の foojay プラグインが自動で取ってくる）
- Kotlin for Forge 6.3 以上（Mod の実行時に必要。開発環境では依存関係として自動で入る）

## よく使うコマンド

```sh
# core のテスト
./gradlew :core:test

# Minecraft を開発環境で起動
./gradlew :mod:runClient
./gradlew :mod:runServer
```

`.keshin` は `mod/run/keshin/avatars/` に置くと、ゲーム内の ActionMenu（R キーで開閉）→ アバター に並ぶ。

### アバターの用意

変換ツールは `converter/` に C# で作っている（glTF / VRM を読む CLI。Unity のアドオンはその後）。CLI ができるまでは `.keshin` を作る手段がない。

### ギミックと表情

ゲーム内の ActionMenu では、「表情」「エモート」「ギミック」から使う。ギミックのページはアバターの表情メニューと同じ並びで、
トグル・ボタン・サブメニュー・つまみ（円形・2 軸・4 軸）が動く。ギミックの値と表情はほかのプレイヤーにも同期し、
`saved` のパラメーターはアバターごとに `keshin/params/` へ保存する。

再生できないもの:
- 2 次元のブレンドツリー（1 次元として扱う）、サブステートマシンの入口遷移、遷移の割り込み、レイヤーのマスク・加算合成
- Base / Gesture / Action レイヤー（体の動きは Mod 側の動き）、パーティクル・音・PhysBone の設定の切り替え

### P2P での配布

アバター本体は利用者同士の直接通信（P2P）で配る。サーバーは仲介だけを行い、本体が届くまではバニラのスキンで表示する。

- P2P は最初から有効。クライアント設定（`config/keshin-client.toml`、Mod 一覧の「設定」からも変更可）の `p2p.enabled` で切れる
- `p2p.whitelistEnabled` をオンにすると、`p2p.whitelist` に書いた UUID の人とだけつなぐ。許可していない相手には自分の IP アドレスを渡さない
- つなぐのは、同じアバターを使っている描画距離内の人だけ。サーバーが申し込みを中継するので、相手を自分で探すことはない
- サーバー設定の `distribution.relayFull` をオンにすると、10 秒たっても P2P で受け取れない人へサーバーが本体を中継する
- サーバーは中継のとき以外は本体の中身を見ないので、`requireLicenseConfirmed` と `limits` は入ったときにクライアントへ知らせ、受け取った側が守る
- サーバー設定の `distribution.udpPort` を開けると、クライアントは外向きのアドレスをサーバーで調べられる（0 なら公開 STUN サーバーを使う）

画像は初期設定で PNG（可逆）にする。転送量を減らしたいときは `--jpeg` を付けて変換する（透明度は別の可逆画像）。
ほかの人のアバターのテクスチャは、クライアント設定の `display.maxTextureSize`（初期値 2048 px）を超えると縮めて表示する。
上限（ファイル 100 MB、メッシュ・マテリアル・テクスチャ各 512、画像のメモリの合計 256 MB）はサーバー設定の `limits` で変えられる。

## 進み具合

| フェーズ | 内容 | 状態 |
| --- | --- | --- |
| 0 | 26.2 の描画 API の検証（独自パイプライン、画面外描画） | 未着手。`mod/.../render/AvatarRenderHook.kt` に手順を記載 |
| 1 | 変換ツール、`.keshin` 読込、CPU スキニング、基本アニメ、ActionMenu | 描画のつなぎ込み以外はできている |
| 2 | 配布（P2P、サーバーの仲介）、キャッシュ | P2P の中核はテスト済み（損失のある作り物の回線で、複数人からの受け取り・壊れた断片の締め出し・帯域制限・穴あけ）。UDP の実通信とサーバーの仲介は実機未確認 |
| 3 | 身長（scale 属性）、揺れもの、GPU スキニング | 身長は実装済み。揺れものは形式と設定だけ |
| 追加 | エモーション（顔の表情・体のエモート）、アバターのギミックの再生と同期 | 実装済み（変換と再生はテスト済み、Mod 側は実機未確認） |
| 4 | ミラー、カメラ | ミラーボタン（ブロックと状態の切り替え）だけ |
| 5 | 物理掴み、ペン、レシピ | ペンのアイテムとレシピだけ |
| 6 | 暗号化 | 形式に欄だけ用意（今は暗号化ファイルを読まない） |

## 26.2 で要確認の箇所

`mod/` はコンパイルが通るが、次の API が意図どおりに動くかは実機で確かめていない。ソースでは `26.2 要確認` と書いてある。

- `GuiGraphicsExtractor` の `blit` / `centeredText` / `pose()`（26.1 で GuiGraphics から改名）
- `Minecraft.gui.screen()` と `gui.hud.setOverlayMessage`（26.2 で移動）
- `RegisterClientPayloadHandlersEvent` のパッケージと `register` の形、`playToClient(type, codec)`
- `CalculatePlayerTurnEvent.mouseSensitivity`、`InputEvent.InteractionKeyMappingTriggered`
- `Item.Properties.setId` / `BlockBehaviour.Properties.setId`（26.2 で ResourceKey の置き場所が変わった）
- `NativeImage.read`、`DynamicTexture` のコンストラクタ、`TextureManager.register` / `release`（アバターのアイコン）
- `PacketDistributor.sendToPlayersTrackingEntity`、`ServerPlayer.connection.hasChannel`
- `Connection#getRemoteAddress`（サーバーの UDP 受付の住所）、`ConfigurationScreen` / `IConfigScreenFactory`（設定画面）
- `org.lwjgl.stb.STBImage.stbi_load_from_memory` と `NativeImage.setPixel` の色の並び（JPEG の展開）

## テクスチャ

`python3 tools/textures/gen_textures.py` で作り直せる。ドット絵は文字のグリッドで書いてあるので、色や形はスクリプトを直す。

| ファイル | 用途 |
| --- | --- |
| `textures/block/mirror_button_{off,lq,hq}.png` | ミラーボタン（上の LED がモードの色） |
| `textures/item/pen.png` | ペン |
| `textures/gui/action_menu/ring.png` | ActionMenu のリング |
| `textures/gui/action_menu/sector_{1..12}.png` | カーソルが指している区画のハイライト（項目数ごとに幅が違う） |
| `textures/gui/action_menu/cursor.png` | ActionMenu のカーソルの点 |
| `textures/gui/action_menu/icon_*.png` | ActionMenu のアイコン（アバター・身長・表情・エモート・ギミック・ミラー・カメラ・設定・閉じる、メニュー項目の種類、体のエモート 6 種） |
| `textures/gui/action_menu/on.png` | オンになっているトグルの印 |
| `keshin_logo.png` | Mod 一覧のロゴ |

## ライセンス

MIT ライセンス（[LICENSE](LICENSE)）。Unity アドオンの `.unitypackage` にも同じ文書（`converter/Keshin.Unity/LICENSE.md`）が入る。

ほかの人が作ったもの:

- スタンプの絵は Microsoft の [Fluent Emoji](https://github.com/microsoft/fluentui-emoji)（MIT ライセンス。文書は `tools/textures/fluent-emoji/LICENSE.txt` と、Mod に入る `mod/src/main/resources/assets/keshin/textures/stamp/fluent-emoji-LICENSE.txt`）
- `gradlew`・`gradlew.bat`・`gradle/wrapper/` は Gradle のもの（Apache License 2.0）
