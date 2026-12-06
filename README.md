# Pebble Index Trigger（Android 独立型 BLE トリガーアプリ）

English version: [README.en.md](README.en.md)

Pebble Index 01 を iPhone + Pebble 公式アプリ（音声メモ・文字起こし・AI）に付けたまま、
Android 側では公式アプリを入れず、リングが発する BLE Advertising を直接受信して
ボタンクリックを汎用トリガーとして解釈する Android アプリです。

- iPhone とのペアリングは維持します。Android はペアリングも GATT 接続もせず、Advertising の受信のみを行います
- Android 側で録音データは取得しません（音声は iPhone 公式アプリ側の担当です）
- 判定したジェスチャーは、設定した Webhook URL へ JSON で POST できます（テストモードでは送信しません）

## 仕組み

```
TriggerService (Foreground Service: connectedDevice)
  -> IndexBleScanner       画面ON=フィルタなし+LOW_LATENCY / 画面OFF=mfr:0x0EEA+BALANCED
  -> AdvertisementParser   Manufacturer Data (Company ID 0x0EEA) / payload 6バイト / flags 0x20 = 録音状態
  -> ButtonStateTracker    OFF->ON = DOWN, ON->OFF = UP（超高速連打は cnt 増加分から復元）
  -> GestureRecognizer     SINGLE / DOUBLE / TRIPLE / HOLD / CLICK_THEN_HOLD / EXTRA_LONG_HOLD
  -> GestureDispatcher     テストモード: ログのみ / 本番モード: Webhook へ POST
```

### リングの識別と payload

- 識別はサービス UUID ではありません。サービス UUID `607B5C9B-3700-4E94-F44A-2DF900BCB0C3` は
  Advertising に載っていないため、UUID フィルタでは受信できません。
- 実際の識別子は **Manufacturer Data の Company ID `0x0EEA`** です。
- payload は 6 バイト: 先頭 4 バイトがフィンガープリント、5 バイト目がコレクション数（シーケンス的な値）、
  6 バイト目が flags です。
- flags の主なビット: `0x20` = 録音状態（ボタン押下に対応。OFF→ON が DOWN、ON→OFF が UP）、
  `0x40` = 要サービス表示、`0x80` = 移動中、`0x10` = デバッグ情報あり、`0x08` = Dark。

### ジェスチャー

| ジェスチャー | 意味 | Webhook の trigger |
|---|---|---|
| SINGLE | シングルクリック | `btn.single` |
| DOUBLE | ダブルクリック | `btn.double` |
| TRIPLE | トリプルクリック | `btn.triple` |
| HOLD_START | 長押し開始（約800ms） | `btn.hold` |
| HOLD_END | 長押し終了 | （送信しません） |
| CLICK_THEN_HOLD | クリック後に長押し | `btn.click_hold` |
| EXTRA_LONG_HOLD | 超長押し（約3秒） | `btn.extra_long_hold` |

## 現在の状態（2026-12-07 時点）

- Foreground Service（種別 `connectedDevice`、停止アクション付き通知）で動作します
- **iPhone の Bluetooth ON（公式アプリ併用）のまま**、受信・ジェスチャー判定・Webhook 実送信まで実機確認済みです
- `BLUETOOTH_SCAN` に `neverForLocation` を付与し、Android 12+ では位置情報権限なしでロック画面中も受信できます
- `SINGLE` / `DOUBLE` / `TRIPLE` / `HOLD` / `EXTRA_LONG_HOLD` を実機で実証済みです（素早い連打も `cnt` 増加分から復元）

### 画面 ON / OFF の2段階スキャン＋消灯ウェイク

画面消灯時の OS 制約と画面点灯時の検出精度を両立するため、2 プロファイルを動的に切り替えます:

1. **画面 ON 時**：**フィルタなし (`null`) + `LOW_LATENCY`**
   - コントローラのハードウェアフィルタ (APCF) によるパケット間引きを避け、100ms 級の短押しや高速連打も確実に拾います。
2. **画面 OFF 時**：**Manufacturer Data ハードウェアフィルタ (`0x0EEA` 全0マスク) + `BALANCED`**（要バッテリー設定「制限なし」）
   - 画面消灯中の 1 回目の押下（`flags & 0x20` または解放後の高速バースト）を検知すると、**画面を点灯＋短くバイブ**して自動で画面 ON 高精度モードへ移行します（1 回目は誤爆防止のためウェイク専用）。

## Webhook 連携

本番モードでは、ジェスチャー確定時に設定した Webhook URL へそのまま POST します
（パスはハードコードしません。URL 自体が設定値です）。

設定方法: アプリ画面の「Webhook URL」欄に自分のエンドポイントの URL を入力して保存し、
モードを「本番」に切り替えます。既定値は例示用のプレースホルダなので必ず書き換えてください。

送信 JSON の形式:

```json
{"trigger":"btn.single","source":"pebble:remote","gesture":"SINGLE","payload":{"label":"Pebble Index 01 Single (シングル)","deviceName":"Pebble Index 01","deviceProfileId":"pebble:default","rawValue":"single"}}
```

受け側は自由です。自前のコントロールサーバー、IFTTT、Home Assistant など、
JSON を受けられるエンドポイントなら何でも使えます。トリガーをどのアクションに
割り付けるかは受け側で決めてください。

利用例: 受け側が「source と trigger から入力 ID を組み立てる」方式のコントロールサーバー
（例: `pebble:btn.single`）であれば、そのまま観測入力として割り付けできます。

## セキュリティ注意

- BLE Advertising は無認証の放送です。近くの第三者の端末でも同じ信号を受信できます。
- リングのトリガーに機密性の高い操作や特権操作を割り付けないでください。
- Webhook の受け側では、必要に応じて認証・重複排除・レート制限を行ってください。

## 既知の制約

- 押下直後に iPhone 公式アプリが録音データを吸い上げるため BLE 接続している数秒間は、
  リングの Advertising が一時停止することがあります（転送が終われば通常通り受信できます）。
- BLE Advertising には配送保証がなく、検出遅延が出ることがあります。
  長押し判定（800ms）やシングル確定待ち（900ms）は実機調整前提の暫定値です。
- 一部の端末では、別アプリがバックグラウンド BLE 接続を試みたタイミングでシステム全体の
  BLE スキャンが一時停止され、画面 OFF 中は再開されないことがあります。

## ビルド

```
./gradlew :app:testDebugUnitTest :app:assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

- Android 12+ では BLUETOOTH_SCAN の実行時許可が必要です
- パッケージ名: `com.pebbleindex.trigger`

## ドキュメント

- [docs/TECHNICAL_NOTES.md](docs/TECHNICAL_NOTES.md) — 実測で得た技術知見のまとめ

## ライセンス

MIT License（[LICENSE](LICENSE) 参照）
