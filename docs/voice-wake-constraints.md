# 声かけで起動するための Android の制約

ASTR は「スリープ中でも、アプリを開いていなくても、声をかければ応答する」ことを目指しています。これを実現するうえでの Android の制約と、取れる方針をまとめます。

調査日: 2026-12-15。対象は Android 11（API 30）以上で、`targetSdk` は最新を想定しています。

## 制約

### 1. 端末のホットワード検出は使えない

- Google アシスタントの「OK Google」は、低消費電力で常に声を検出しています。これは `VoiceInteractionService` から `AlwaysOnHotwordDetector`（端末の DSP）や `HotwordDetectionService` を使う仕組みです。
- これらはシステム API で、公開 SDK のリファレンスに載っていません。プリインストールの特権アプリ向けです。そのため、Play ストアで配布するアプリでは使えないと考えます。ただし、使えないと明記した文書は見つけていません。
- そのため、ASTR は自前のウェイクワード検出をアプリ内で動かし、マイクの音声を常に解析する必要があります。

### 2. マイクのフォアグラウンドサービスは開始できる場面が限られる

- バックグラウンドでマイクを使い続けるには、`foregroundServiceType="microphone"` のフォアグラウンドサービスが必要です。`FOREGROUND_SERVICE_MICROPHONE` 権限と、実行時の `RECORD_AUDIO` 権限が要ります。常に通知が表示されます。
- `RECORD_AUDIO` は「使用中のみ」の権限なので、このサービスはアプリが画面に出ている間にしか開始できません。バックグラウンドから開始すると、Android 14 以降では例外になります。
- 端末の再起動後に `BOOT_COMPLETED` から自動で開始することもできません（Android 14 以降）。再起動のたびに、ユーザーがアプリを開くか、通知やウィジェットを操作する必要があります。
- 例外もあります。ユーザーが選んだ `VoiceInteractionService` を提供するアプリは、バックグラウンドからでもマイクを使えます。ウィジェットや通知の操作から開始したサービスも同様です。

### 3. 電池と省電力機能

- マイクを常時開いて解析し続けると電池を消費します。
- 一部メーカーの独自の省電力機能が、フォアグラウンドサービスを止めることがあります。ユーザーに電池の最適化を外してもらう案内が必要になる場合があります。

## 取れる方針

| 方針 | できること | 制約 |
| --- | --- | --- |
| A. デフォルトのデジタルアシスタントになる（`VoiceInteractionService` を実装） | ユーザーが設定で ASTR を選ぶと、システムが常に起動しておき、マイクのサービスをバックグラウンドから開始できる。電源ボタン長押しなどのアシスタント起動でも呼び出せる | ユーザーが設定画面で選ぶ必要がある。端末のホットワード検出は使えないので、検出は自前 |
| B. マイクのフォアグラウンドサービスを常駐させる | アプリを一度開けば、その後はスリープ中も声かけで応答できる | 再起動のたびに開き直す必要がある。通知が常に出る |
| C. 声かけ以外の起動手段を併用する | ウィジェット、通知、クイック設定タイルから素早く起動 | ハンズフリーではない |

**推奨**: A を目標にし、A を設定していない人向けに B、補助として C を用意する構成です。どの方針でも、ウェイクワードは端末内で動く軽い検出器で見つけます。本格的な音声認識や AI との通信は検出後だけ行い、電池の消費を抑えます。

「アプリを一度も開かずに、再起動直後から声に反応する」ことは、A を設定してもらわない限り実現できない見込みです。

## 未決事項

- **消費電力**（2026-12-15 に先送りを決定）: 試作品ができたら、実機で電池の減り方を測る。ウェイクワード検出を常に動かした状態で測る。その結果から、検出器の選び方や待ち受けの方式を決める。

## 出典

- [Restrictions on starting a foreground service from the background](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)
- [Foreground service types: Microphone](https://developer.android.com/develop/background-work/services/fgs/service-types)
- [Android 15 behavior changes: BOOT_COMPLETED から開始できない FGS](https://developer.android.com/about/versions/15/behavior-changes-15)
- [VoiceInteractionService](https://developer.android.com/reference/android/service/voice/VoiceInteractionService)
- [AOSP: Voice interaction](https://source.android.com/docs/automotive/voice/voice_interaction_guide)（OEM が特権権限を付与し、ホットワードは SoundTrigger 経由）
