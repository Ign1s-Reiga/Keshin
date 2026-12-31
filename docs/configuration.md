# 設定とアバターの受け渡し

## アバターの受け渡し（P2P）

アバターの本体（`.keshin`）は、プレイヤー同士の直接通信（P2P）で受け渡します。サーバーは申し込みを仲介するだけで、本体が届くまではバニラのスキンで表示します。

- つなぐのは、両方が P2P を有効にしていて、同じワールドの描画距離の範囲内にいる相手だけです。相手を自分で探すことはありません
- つないだ相手には、自分の IP アドレスが伝わります。気になるときは `p2p.whitelistEnabled` をオンにして、`p2p.whitelist` に書いた UUID の人とだけつなぎます。許可していない相手には、自分の IP アドレスを渡しません。一覧はサーバーへは送りません
- P2P を切ることもできます（`p2p.enabled`）。そのときは、サーバーが本体を中継していればそれを受け取り、いなければバニラのスキンで表示します
- サーバー設定の `distribution.relayFull` をオンにすると、10 秒たっても P2P で受け取れない人へ、サーバーが本体を中継します
- サーバーは中継のとき以外は本体の中身を見ません。そのため `requireLicenseConfirmed` と `limits` は、入ったときにクライアントへ知らせ、受け取った側が守ります

テクスチャは初期設定で PNG（可逆）です。転送量を減らしたいときは、変換ツールに `--jpeg` を付けます（透明度は別の可逆の画像）。

## クライアント設定

`config/keshin-client.toml` です。Mod 一覧の「設定」からも変えられます。

| 項目 | 初期値 | 意味 |
| --- | --- | --- |
| `p2p.enabled` | `true` | ほかのプレイヤーと直接つないでアバターを受け渡す |
| `p2p.whitelistEnabled` | `false` | オンにすると、`p2p.whitelist` にある UUID のプレイヤーとだけつなぐ |
| `p2p.whitelist` | 空 | つないでよいプレイヤーの UUID |
| `p2p.maxPeers` | `8` | 同時につなぐ人数の上限 |
| `p2p.uploadKiBPerSec` | `1024` | ほかのプレイヤーへ配る量の上限（KiB/秒） |
| `p2p.stunServers` | `stun.cloudflare.com:3478` | 外向きのアドレスを調べる公開 STUN サーバー（ホスト名:ポート）。空にすると使わない |
| `display.maxTextureSize` | `2048` | ほかの人のアバターで、1 辺がこれより大きいテクスチャを縮める（px）。自分のアバターには掛けない。メモリが足りないときに下げる |
| `display.fxaa` | `true` | 画面全体に FXAA を掛けて、縁のギザギザをなめらかにする |
| `display.convertedShadersForOthers` | `false` | ほかの人のアバターも、持ち主が選んでいれば変換シェーダーで描く。パイプラインとテクスチャが増えるぶん重い |
| `display.hqMirror` | `true` | 鏡に空と地形も映す（ワールドをもう 1 回描くので重い）。オフにすると、鏡の前のプレイヤーだけを単色の背景に映す |
| `sound.avatarSoundVolume` | `100` | アバターの音（AudioSource）の大きさ（%）。0 にすると鳴らさない。Minecraft の音量の「プレイヤー」も掛かる |
| `sound.maxAvatarSounds` | `4` | 同時に鳴らすアバターの音の数の上限（0～6）。超えるときは大きく聞こえるものから鳴らす。Minecraft が流しながら鳴らせる音は 8 つまでで、音楽やジュークボックスも使う |
| `particles.maxAvatarParticles` | `2000` | アバター 1 体が同時に出しておくパーティクルの粒の数の上限（0～20000）。0 にすると出さない。超える分の粒は出さない。多いほど重い |
| `debug.testNpc` | `false` | ActionMenu に「試し用の NPC」を出す。自分の画面にだけいる NPC にアバターを着せて、ひとりで揺れものを掴む・手が当たるといった動きを試せる（[開発の説明](development.md#試し用の-npc)） |

`fxaa`・`convertedShadersForOthers`・`hqMirror` は、ActionMenu の「設定」からも切り替えられます。

## サーバー設定

NeoForge のサーバー設定（ワールドの `serverconfig/keshin-server.toml`）です。

| 項目 | 初期値 | 意味 |
| --- | --- | --- |
| `allowUploads` | `true` | プレイヤーがアバターを公開して、ほかのプレイヤーに見せることを許す |
| `requireLicenseConfirmed` | `true` | 変換のときに「利用規約を確認した」と申告されたアバターだけを表示させる |
| `minHeight`・`maxHeight` | `0.4`・`5.0` | 身長の下限と上限（m） |
| `limits.maxAvatarKiB` | `102400` | 1 アバターの最大の大きさ（KiB） |
| `limits.maxTriangles` | `70000` | 1 アバターの最大のポリゴン数（ギミックで出す衣装も含む） |
| `limits.maxMeshes`・`maxMaterials`・`maxTextures` | `512` | メッシュ・マテリアル・テクスチャの数の上限 |
| `limits.maxTextureMemoryMiB` | `256` | テクスチャを展開したときのメモリの合計の上限（MiB） |
| `limits.maxSpringChains`・`maxColliders` | `512`・`256` | 揺れものとコライダーの数の上限。毎フレーム計算するので、増やすと重くなる |
| `distribution.relayFull` | `false` | P2P でつながらない相手へ、サーバーが本体も中継する。サーバーの上りの回線を多く使う |
| `distribution.relayKiBPerTickPerPlayer` | `64` | 1 プレイヤーへ 1 tick に中継するデータの上限（KiB） |
| `distribution.udpPort` | `0` | 外向きのアドレスを調べる UDP の受付のポート。0 なら開かない（クライアントは公開 STUN サーバーを使う） |
| `distribution.storeMiB` | `1024` | サーバーに保存する中継用の本体の合計の上限（MiB）。超えたら古いものから消す |
| `stickers.allowStickers` | `true` | プレイヤーがワールドにステッカーを置けるようにする。絵はサーバーが AVIF に変えて配る |
| `stickers.maxPerPlayer` | `5` | 1 人が同時に置けるステッカーの数。超えると、その人の一番古いものが消える |
| `stickers.maxUploadKiB` | `4096` | 送られてくる元のファイルの大きさの上限（KiB） |
| `stickers.maxAvifKiB` | `1024` | 変えた AVIF の大きさの上限（KiB） |
| `stickers.avifencPath` | 空 | AVIF に変える avifenc（libavif）の場所。空なら、サーバーのフォルダの `keshin/bin/libavif-1.4.2/` のものを使う |
| `stickers.downloadAvifenc` | `true` | avifenc が無いとき、GitHub の libavif v1.4.2 の公式リリースから取ってくる（決め打ちの SHA-256 と照らす） |
| `pen.allowPen` | `true` | ペンで空中に線を描けるようにする。線は同じディメンションの人に見える |
| `pen.penLifetimeSeconds` | `600` | 線が消えるまでの時間（秒。最後に点を足してから数える）。0 なら、描いた人が抜けるか消すまで残す |
| `pen.penMaxPoints` | `20000` | 1 人が同時に持てる線の点の数（点はおよそ 1 cm ごとに打つ）。超えて描くと、その人の古い線から消える |
| `pen.penEraseOthers` | `true` | 消しゴムで、ほかの人が描いた線も消せるようにする。オフなら自分の線だけを消せる |
| `itemGrab.allowItemGrab` | `true` | 落ちているアイテムを、揺れものと同じキー（G）で掴んで動かす・投げる・拾うことを許す |

線はワールドに保存しません。描いた人がサーバーから抜けると、その人の線は消えます。

## ゲームのフォルダの中身

| フォルダ | 中身 |
| --- | --- |
| `keshin/avatars/` | 自分のアバター（`.keshin`）。アバター選択画面に並ぶ |
| `keshin/stickers/` | ステッカーにする画像（PNG・JPEG・GIF） |
| `keshin/params/` | アバターごとの、保存するギミックの値 |
| `keshin/cache/` | ほかの人から受け取ったアバター |
