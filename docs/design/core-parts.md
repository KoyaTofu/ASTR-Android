# コア部品一覧

複数の機能が共有する、ユーザーからは直接見えない仕組みを並べた一覧です。AI を呼ぶ仕組みも含めて、すべて定形です。コードでは core と呼びます。

- 番号は C の後に分類の番号と連番です（例：C1-5）。一度付けたら変えません。
- どのユースケースで使うかは、[台帳](ledger.md)に書きます。ここには書きません。
- クラスの名前は、作るときに変わることがあります。「-」は、まだ決めていないものです。

## C1. AI の土台

| 番号 | 部品 | クラス | 時期 |
| --- | --- | --- | --- |
| C1-1 | クラウドの LLM を呼ぶ | `LlmClient` | 試作 |
| C1-2 | 双子への指示を組み立てる（名前、話し方、性格、ユーザー情報を入れる） | `PromptBuilder` | 試作 |
| C1-3 | 会話の文脈を管理する（直近の会話、長くなったら要約） | `PromptBuilder` | 試作 |
| C1-4 | 記憶から関係するものを取り出す | `PromptBuilder` | 試作 |
| C1-5 | 道具の呼び出し（AI が選んだ道具を実行し、結果を返す） | `AiToolbox` | 試作 |
| C1-6 | 実行前の確認（消す、送るなど取り消せないものは聞き返す） | `MemoryFeature の状態` | 試作 |
| C1-7 | AI が答えられないときの予備（決まった文、音） | `FallbackLines` | 試作 |
| C1-8 | AI の使用量を数える（トークン数を記録し、費用の目安を出す） | `UsageMeter`、`UsageRepository` | 試作 |

## C2. 音声

| 番号 | 部品 | クラス | 時期 |
| --- | --- | --- | --- |
| C2-1 | 音声認識（声から文字） | `SpeechToText` | 試作 |
| C2-2 | 音声合成（文字から声） | `SpeechOutput` | 試作 |
| C2-3 | 話し始め・話し終わりと割り込みの検出 | `SpeechToText` | 試作 |
| C2-4 | マイク管理（使う・完全に手放す） | `MicrophoneGate` | 試作 |
| C2-5 | 音の出口の管理（スピーカー、イヤホン、アラーム音量）と、アラームの機械音 | `AlarmRinger`、`SpeechOutput` | 試作 |
| C2-6 | ウェイクワードの検出 | - | 後 |
| C2-7 | 声の照合（本人かどうか） | - | 後 |

## C3. 状態と時間

| 番号 | 部品 | クラス | 時期 |
| --- | --- | --- | --- |
| C3-1 | モード管理（通常・聞かない・話せないの切り替えと優先順位） | `ModeController` | 試作 |
| C3-2 | 時間割の計算（曜日と例外日から、いつ何をするか決める） | `TimetableCalculator` | 試作 |
| C3-3 | 決めた時刻に動かす（正確なものと、数分遅れてよいもの） | `WakeScheduler` | 試作 |
| C3-4 | ロック画面の上に全画面で出す | - | 後 |
| C3-5 | 常駐サービス（画面を閉じても話せる、鳴らし続ける） | `AstrVoiceService`、`RingService` | 試作 |
| C3-6 | 条件つきの定期処理（充電中・待機中に 1 日 1 回） | - | 後 |
| C3-7 | 端末の状態の監視（電池、充電、明るさ、ネット接続） | `NetworkMonitor` | 試作（ネットのみ） |

## C4. データの仕組み

| 番号 | 部品 | クラス | 時期 |
| --- | --- | --- | --- |
| C4-1 | 端末内のデータベース（議事録、ユーザー情報、日記、時間割、設定） | `AstrDatabase` | 試作 |
| C4-2 | 保存データの暗号化 | `SecretCipher`、`TextCipher` | 試作 |
| C4-3 | ユーザー情報の更新履歴（いつの会話で知ったか、昨日変わった点） | `MemoryRepository` | 試作 |
| C4-4 | 暗号化ファイルへの書き出しと読み込み | - | 後 |
| C4-5 | 使用量の計測 | - | 後 |
| C4-6 | ネットが戻るまでの送信待ち | `ConversationRepository` | 試作 |

## C5. 外部と通知

| 番号 | 部品 | クラス | 時期 |
| --- | --- | --- | --- |
| C5-1 | 天気の取得と、地名からの場所探し | - | 後 |
| C5-2 | カレンダーの読み書き | - | 後 |
| C5-3 | 他アプリの通知の取得と、アプリごとの絞り込み | - | 後 |
| C5-4 | ASTR 自身の通知（状態の常駐表示、リマインド、充電忘れ） | `AstrNotifier`、`QuietNotifier`、`TimerNotifier` | 試作 |
| C5-5 | 権限の確認と案内 | `PermissionChecker` | 試作 |

## C6. データの置き場

機能や画面が、データを読み書きする入口（Repository）です。

| 番号 | 部品 | クラス | 時期 |
| --- | --- | --- | --- |
| C6-1 | 設定の置き場 | `SettingsRepository` | 試作 |
| C6-2 | 会話の置き場 | `ConversationRepository` | 試作 |
| C6-3 | 時間割の置き場 | `TimetableRepository` | 試作 |
| C6-4 | 記憶の置き場 | `MemoryRepository` | 試作 |
| C6-5 | 聞かないモードの置き場 | `QuietStatusRepository` | 試作 |
| C6-6 | タイマーの置き場 | `TimerRepository` | 試作 |

## 外に出る所

アプリの外の相手と、そこへ出るクラスです。ここにないクラスは、外に出ません。`scripts/check_ledger.py` が、コードと両方向で突き合わせます。

| 相手 | 外に出るクラス |
| --- | --- |
| Anthropic の API | `AnthropicLlmClient`、`AiModule` |
| データベース | `AstrDatabase`、`ConversationDao`、`UsageDao`、`QuietStatusRepository`、`TimetableDao`、`TimerRepository`、`MemoryRepository`、`DataModule` |
| DataStore | `DataStoreSettingsRepository`、`TextCipher`、`DataModule` |
| Android Keystore | `SecretCipher` |
| Android の接続の知らせ | `NetworkMonitor` |
| Android の音声認識 | `AndroidSpeechToText` |
| Android の読み上げ | `AndroidSpeechOutput` |
| Android の通知 | `AstrNotifier`、`AndroidQuietNotifier`、`TimerNotifier` |
| Android のアラーム | `AlarmManagerWakeScheduler` |
| スピーカーとバイブ | `AndroidAlarmRinger` |
| Android の設定の画面 | `ConversationScreen` |
| ブラウザ | `ConversationScreen`、`SettingsScreen` |
