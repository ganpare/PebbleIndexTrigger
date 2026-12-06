# Technical Notes — Pebble Index 01 BLE Advertising の実測知見

本アプリの開発過程で実機測定により確認した知見のまとめです。
特定の個人環境に依存する記述（端末型番、アドレス、ネットワーク情報）は含みません。

## 識別子は Company ID

- 当初はサービス UUID `607B5C9B-3700-4E94-F44A-2DF900BCB0C3` でフィルタしていたが、
  この UUID は Advertising に載っておらず、永遠に受信できなかった。
- 実際に Advertising に載っているのは Manufacturer Data で、Company ID は `0x0EEA`。
  payload は 6 バイト `<fp0> <fp1> <fp2> <fp3> <cnt> <flags>` の形（先頭4バイトはフィンガープリント）。
- 5バイト目（`cnt` / `truncatedCollectionCount`）は録音完了時や状態変化時に増える 1 バイトのカウンタ的な値
  （押下していない区間でも増えることがある）。
- 6バイト目 `flags` の `0x20` が録音状態ビットで、ボタン押下に対応する
  （OFF→ON = 押下開始、ON→OFF = 解放）。

## 権限まわりの落とし穴（`neverForLocation` の重要性）

- Android 12+ で `BLUETOOTH_SCAN` に `neverForLocation` を付けない設計にすると位置情報権限（`ACCESS_FINE_LOCATION`）が必須になる。
- しかも通常の「アプリの使用中のみ許可」では、画面ロック等でバックグラウンド扱いになった瞬間に OS 側で
  `Skipping client: permission=false matches=true` となり全パケットが無言破棄される。
- 実測の結果、**`BLUETOOTH_SCAN` に `android:usesPermissionFlags="neverForLocation"` を付けても Pebble Index 01（`0x0EEA`）は問題なく受信できた**。
  これにより位置情報権限への依存を排除でき、ロック画面中も継続受信できる（`ACCESS_FINE_LOCATION` は Android 11 以下向け `maxSdkVersion="30"` のみ）。

## 時刻の統一

- ジェスチャー判定の時刻は ScanResult が持つ `elapsedRealtimeNanos` 系の時刻に統一すること。
  `System.nanoTime()` と混在させると、確定タイマーが永遠に来ないバグになった（修正済み）。

## 画面 ON / OFF の2プロファイル設計と消灯ウェイク方式

実測により、ハードウェアフィルタとスキャンモードには明確なトレードオフがあることが判明した：

- **画面 ON 時にハードウェアフィルタ（APCF）を付けると間引きが起きる**：
  `0x0EEA` 全0マスクのハードウェアフィルタを付けた状態では、`LOW_LATENCY` 指定でもコントローラ側で数秒単位のパケット欠落・遅延が発生した（別端末の独立 BLE スキャンとの同時観測で確認）。
- **画面 OFF 時はハードウェアフィルタ＋`BALANCED` が必須**：
  フィルタなしや `LOW_LATENCY` は画面消灯時に OS に停止される。また `payload[5]` に `0x20` ビットマスクを掛けたフィルタはコントローラ側で全弾きされたため、実績のある全0マスク（Company ID 一致）を採用した。

この両立策として、本アプリは次の2段階設計を採用している：

1. **画面 ON 時**：**フィルタなし (`null`) + `SCAN_MODE_LOW_LATENCY`** — 100ms 級の短押しから高速連打まで全パケットをリアルタイム受信。
2. **画面 OFF 時**：**`mfr:0x0EEA` 全0マスク + `SCAN_MODE_BALANCED`**（Foreground Service `connectedDevice` ＋バッテリー制限「制限なし」）で待機。
   1 回目の押下（`flags & 0x20` または解放後 3 秒高速バーストの 2 秒以内連続受信）を検知したら、**`WakeLock` で画面を点灯＋短くバイブ**して自動で画面 ON 高精度モードへ移行する（1 回目は誤爆防止でウェイク専用）。
3. モード切替時は Foreground Service を落とさずスキャナのみ再起動し、状態機械（`ButtonStateTracker` / `GestureRecognizer`）をリセットする。

## iPhone 併用時・他アプリとの干渉について

- **iPhone Bluetooth ON（公式アプリ併用）は成立する**：
  上記のハードウェアフィルタ間引きと `permission=false` を解消した後は、iPhone の Bluetooth ON のまま安定してトリガーを検出できることを確認済み。
- **iPhone 録音転送中の一時停止**：
  押下直後に iPhone 公式アプリが録音データを吸い上げるため BLE 接続している数秒間は、リング側の Advertising が一時停止することがある（仕様上の挙動）。
- **端末内他アプリの BLE 接続による干渉**：
  一部の Android 端末（OEM スタック）では、別の常駐アプリがバックグラウンド BLE 接続を試みる瞬間にシステム全体の BLE スキャンが一時停止され、画面 OFF 中は再開されないことがある。長時間消灯待機の安定化には、消灯中の定期スキャン張り直しや `PendingIntent` スキャン方式が今後の改善候補となる。

## ジェスチャー判定と素早い連打の `cnt` 救済

- 長押しには専用信号がなく時間で判定する。唯一の信号は録音状態ビット（`flags & 0x20`）。
- 解放時に 800ms 未満ならクリック（`SINGLE`/`DOUBLE`/`TRIPLE`）、押下継続が 800ms を超えたらその時点で `HOLD_START`、3 秒超は `EXTRA_LONG_HOLD`、短押し後の長押しは `CLICK_THEN_HOLD`。
- **素早い連打の救済**：BLE Advertising は約 100ms 間隔のため、離している時間が 100ms 未満の素早い連打では `OFF` パケットを挟めず 1 回の押しに見えることがある。
  本アプリでは、800ms 未満の短押し中に `DOWN→UP` 間で `cnt`（5 バイト目）が増えた差分（`+2` / `+3`、1 バイト折り返し対応）からクリック数を復元しており、素早いダブル・トリプルクリックも検出できる（長押しには適用しないため誤爆しない）。
- 副作用：長押し中などは iPhone 側でも並行して録音が進む。

## ログ

- アプリ内ファイル `files/pebble.log` に永続化（Advertising はパターン変化時のみ記録）。
  `adb shell run-as com.pebbleindex.trigger cat files/pebble.log` で読める。
- logcat（タグ `PebbleTrigger`）にもミラーしている。

## セキュリティ

- BLE Advertising は無認証の放送であり、近くの別の端末でも同じ信号を拾える。
  機密操作をリングトリガーに割り付けないこと。
