# 文書の対応表

ファイル名は英語なので、日本語の名前と中身をここに並べます。フォルダごとに分けています。

## 決まったこと（design）

上の 5 つは、決める順に並べています。台帳は、ユースケース、機能、コア部品をつなぐ表です。

| 名前 | ファイル | 中身 |
| --- | --- | --- |
| 構想のマインドマップ | [concept-mindmap.md](design/concept-mindmap.md) | 何を目指し、何をしないか |
| ユーザーシナリオ | [user-scenarios.md](design/user-scenarios.md) | 一日の中でどう使うか |
| ユースケース一覧 | [usecases.md](design/usecases.md) | 利用者ができること（UC2-7 など）と、作る時期 |
| 機能一覧 | [features.md](design/features.md) | リモコンのボタン（F-001 など）だけの一覧と、作る順番 |
| 全体の設計 | [architecture.md](design/architecture.md) | アプリ全体の仕組みと処理の流れ |
| 台帳 | [ledger.md](design/ledger.md) | どのユースケースに、どの機能とコア部品が要るか |
| コア部品一覧 | [core-parts.md](design/core-parts.md) | 機能を支える部品（C1-5 など）と、作る時期 |
| 汎用アーキテクチャ | [architecture-base.md](design/architecture-base.md) | 土台のクラスとファイルの置き場所 |
| 声かけの制約 | [voice-wake-constraints.md](design/voice-wake-constraints.md) | 声で起動するときの Android の制約 |

## 先のこと（future）

今は使わない、「やるなら、こうする」という方針です。

| 名前 | ファイル | 中身 |
| --- | --- | --- |
| 非同期の方針 | [async.md](future/async.md) | 機能が長い仕事を待つときの作り方 |

## 判断の理由（adr）

| 名前 | ファイル | 中身 |
| --- | --- | --- |
| 判断の一覧 | [README.md](adr/README.md) | D-01 などの判断の番号、題名、状態。1 件ずつのファイルへ進める |

## 仕様書（specs）

| 名前 | ファイル | 中身 |
| --- | --- | --- |
| 基本の会話 | [basic-conversation.md](specs/basic-conversation.md) | 双子と声や文字で話す動き |
| 会話の窓口係と進行役 | [conversation-desk.md](specs/conversation-desk.md) | 窓口係、進行役、会話の画面のシートと、F-006、F-007 |
| 設定と API キー | [profile-settings.md](specs/profile-settings.md) | API キー、目安額、ドル円レートの機能のシート |
| 聞かないモードと時間割 | [quiet-timetable.md](specs/quiet-timetable.md) | 聞かないモード、時間割の予定と例外日のシート |
| タイマー | [timer.md](specs/timer.md) | タイマーをかける、止める機能のシート |
| 双子のプロフィールとはじめて使う日 | [twin-profile.md](specs/twin-profile.md) | 名前、話し方、性格と、はじめての設定の流れのシート |
| 記憶 | [memory.md](specs/memory.md) | 覚えていることと議事録を扱う機能のシート |
| 推測の記録 | [guesses.md](specs/guesses.md) | 試作で、AI が推測で埋めた所の一覧 |
| 基本の会話のデータ | [basic-conversation-data.md](specs/basic-conversation-data.md) | 会話で保存するデータの表 |

## 進め方の決まり（rules）

| 名前 | ファイル | 中身 |
| --- | --- | --- |
| 依頼と認識合わせ | [alignment.md](rules/alignment.md) | 人と AI の分担、シートの書き方 |
| 用語集 | [glossary.md](rules/glossary.md) | 言葉の意味と、使わない言い方 |
| データの表の書き方 | [data-tables.md](rules/data-tables.md) | 表の列と、名前の付け方 |
| テストの方針 | [testing.md](rules/testing.md) | テストの種類、番号、書き方 |
| AI 開発の根拠 | [ai-development.md](rules/ai-development.md) | 今の進め方にした理由 |

## 手順（guides）

| 名前 | ファイル | 中身 |
| --- | --- | --- |
| API キーの用意 | [api-key.md](guides/api-key.md) | API キーの作り方。アプリからも開く |
| 実機で試す | [device-test.md](guides/device-test.md) | 作ったアプリをスマホに入れる手順 |
