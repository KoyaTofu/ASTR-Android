# 機能一覧

機能（リモコンのボタン 1 つと、その結果）を、番号つきで並べた一覧です。[ユースケース](usecases.md)から要るボタンを洗い出して作り、全体の設計より先に決めます。決める順番は[依頼と認識合わせ](../rules/alignment.md)の 1 章にあります。

- 番号は F-001 の形で、足した順に付けます。番号は変えず、やめた機能も行を残します。
- どのユースケースで使うかは、[台帳](ledger.md)に書きます。ここには書きません。
- 機能が使う部品は、[コア部品一覧](core-parts.md)に分けて並べます。
- 仕様書の列は、シートができるまで「未着手」と書きます。コードの列は、ボタンができたら「作成済み」にします。
- この一覧にはボタンだけを並べます。中身は、機能ごとの認識合わせシートで詰めます。

試作の対象の 29 個のユースケースから洗い出しました。時期が「後」のユースケースは、まだ洗い出していません。

## 一覧

| 番号 | 機能 | 機能クラス | 仕様書 | コード |
| --- | --- | --- | --- | --- |
| F-001 | API キーを保存する | `TwinProfileFeature` | [設定と API キー](../specs/profile-settings.md) | 作成済み |
| F-002 | 双子の設定を読む | `TwinProfileFeature` | [設定と API キー](../specs/profile-settings.md) | 作成済み |
| F-003 | API キーを消す | `TwinProfileFeature` | [設定と API キー](../specs/profile-settings.md) | 作成済み |
| F-004 | 月間目安額を変える | `TwinProfileFeature` | [設定と API キー](../specs/profile-settings.md) | 作成済み |
| F-005 | ドル円レートを変える | `TwinProfileFeature` | [設定と API キー](../specs/profile-settings.md) | 作成済み |
| F-006 | 目安額の知らせを出す | `TwinProfileFeature` | [会話の窓口係と進行役](../specs/conversation-desk.md) | 作成済み |
| F-007 | 目安額の知らせを閉じる | `TwinProfileFeature` | [会話の窓口係と進行役](../specs/conversation-desk.md) | 作成済み |
| F-008 | クラウドへの送信に同意する | `TwinProfileFeature` | [双子のプロフィール](../specs/twin-profile.md) | 作成済み |
| F-009 | 双子の名前と象徴を決める | `TwinProfileFeature` | [双子のプロフィール](../specs/twin-profile.md) | 作成済み |
| F-010 | 話し方を変える | `TwinProfileFeature` | [双子のプロフィール](../specs/twin-profile.md) | 作成済み |
| F-011 | 性格の質問に答える | `TwinProfileFeature` | [双子のプロフィール](../specs/twin-profile.md) | 作成済み |
| F-012 | 性格の土台を保存する | `TwinProfileFeature` | [双子のプロフィール](../specs/twin-profile.md) | 作成済み |
| F-013 | はじめての設定を終える | `TwinProfileFeature` | [双子のプロフィール](../specs/twin-profile.md) | 作成済み |
| F-014 | 最初のあいさつを済ませる | `TwinProfileFeature` | [双子のプロフィール](../specs/twin-profile.md) | 作成済み |
| F-015 | 聞かないモードを始める | `QuietModeFeature` | [聞かないモードと時間割](../specs/quiet-timetable.md) | 作成済み |
| F-016 | 聞かないモードを解除する | `QuietModeFeature` | [聞かないモードと時間割](../specs/quiet-timetable.md) | 作成済み |
| F-017 | 聞かないモードを今の時刻に合わせる | `QuietModeFeature` | [聞かないモードと時間割](../specs/quiet-timetable.md) | 作成済み |
| F-018 | 時間割の予定を保存する | `AlarmFeature` | [聞かないモードと時間割](../specs/quiet-timetable.md) | 作成済み |
| F-019 | 時間割の予定を消す | `AlarmFeature` | [聞かないモードと時間割](../specs/quiet-timetable.md) | 作成済み |
| F-020 | 例外日を足す | `AlarmFeature` | [聞かないモードと時間割](../specs/quiet-timetable.md) | 作成済み |
| F-021 | 例外日を消す | `AlarmFeature` | [聞かないモードと時間割](../specs/quiet-timetable.md) | 作成済み |
| F-022 | タイマーをかける | `AlarmFeature` | [タイマー](../specs/timer.md) | 作成済み |
| F-023 | タイマーを止める | `AlarmFeature` | [タイマー](../specs/timer.md) | 作成済み |
| F-024 | タイマーを今の時刻に合わせる | `AlarmFeature` | [タイマー](../specs/timer.md) | 作成済み |
| F-025 | 記憶を足す | `MemoryFeature` | [記憶](../specs/memory.md) | 作成済み |
| F-026 | 記憶を直す | `MemoryFeature` | [記憶](../specs/memory.md) | 作成済み |
| F-027 | 記憶を消す | `MemoryFeature` | [記憶](../specs/memory.md) | 作成済み |
| F-028 | 記憶を消すのを決める | `MemoryFeature` | [記憶](../specs/memory.md) | 作成済み |
| F-029 | 記憶を消すのをやめる | `MemoryFeature` | [記憶](../specs/memory.md) | 作成済み |
| F-030 | 議事録を消す | `MemoryFeature` | [記憶](../specs/memory.md) | 作成済み |
| F-031 | API キーが使えるか確かめる | `SavedKeyFeature` | [設定と API キー](../specs/profile-settings.md) | 作成済み |
| F-032 | 声を端末の外に送ってよいかを決める | `TwinProfileFeature` | [設定と API キー](../specs/profile-settings.md) | 作成済み |

## 作る順番

1. 土台と、設定と API キー（F-001〜F-005）
2. 基本の会話（窓口係と進行役。F-006、F-007）
3. 聞かないモードと時間割（F-015〜F-021）
4. タイマー（F-022〜F-024）
5. 記憶（F-025〜F-030）
6. 双子のプロフィールと「はじめて使う日」（F-008〜F-014）
7. 答え合わせで足したもの（F-031、F-032）

会話を先に作るのは、ほかの機能の多くが、AI の道具として会話から呼ばれるためです。「はじめて使う日」を最後にするのは、ほかの画面を順に案内する場面だからです。
