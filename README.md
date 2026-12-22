# ASTR-Android

ASTR は、AI と意思疎通するための Android アプリです。名前は Artificial Symbolic Twin Relationship の略です。AI と双子のように共存する関係を意識しています。

ハンズフリーの音声でやり取りでき、必要なときは画面も使えます。スマホがスリープ中でも、声をかければ応答できることを目指しています。

- 対応 OS: Android 11（API 30）以上
- 状態: 開発初期（空の画面が表示される雛形のみ）

## ドキュメント

文書の一覧は、ここにまとめています。長い文書には、冒頭に章ごとの目次があります。

| 文書 | 書いてあること | いつ読むか |
| --- | --- | --- |
| [AGENTS.md](AGENTS.md) | AI コーディングエージェント向けの指示（技術スタック、コマンド、規約）。`CLAUDE.md` はこれを読み込むだけ | エージェントは毎回読む。人間は決まりを確かめたいとき |
| [docs/design/concept-mindmap.md](docs/design/concept-mindmap.md) | 構想のマインドマップで ◎ と × を付けた結果と、その後に決めたこと | ASTR が何を目指し、何をしないかを確かめたいとき |
| [docs/design/user-scenarios.md](docs/design/user-scenarios.md) | 想定される使い方。はじめて使う日、一日の流れ、場面をまたぐ仕組み | 機能の目的や使われる場面を確かめたいとき |
| [docs/design/features.md](docs/design/features.md) | ユースケース（UC。文書の中の番号は F のまま）、部品（C）、AI の道具（T）の番号つき一覧と、試作か後回しか | 仕様書を書くとき、番号でユースケース・部品・道具を指すとき |
| [docs/design/architecture.md](docs/design/architecture.md) | アプリ全体の設計（ワンウェイデザインとリモコンデザイン、層、処理の例、失敗への備え、パッケージ） | 新しい機能を考えるとき、仕様書を書くとき |
| [docs/design/architecture-base.md](docs/design/architecture-base.md) | 層ごとの土台クラスとファイルの置き場所、弱点への対策 | `arch/` の土台を作るとき、機能のクラスを作るとき |
| [docs/data-tables.md](docs/data-tables.md) | データの表の列、項目名と列名の付け方、値の保存の形 | 仕様書でデータベース、設定、受け渡すデータの形を決めるとき |
| [docs/testing.md](docs/testing.md) | テストの種類と置き場所、仕様書の項目とテストを結ぶ番号、テストコードの書き方 | テストを書くとき、仕様書にテストの項目を書くとき |
| [docs/alignment.md](docs/alignment.md) | 人が AI に依頼するときの進め方。認識合わせシート、誰が決めるか、届け方、不具合の扱い | AI に作業を頼むとき、不具合を伝えるとき |
| [docs/glossary.md](docs/glossary.md) | 文書とコメントで使う言葉の意味と、使わない言い方 | 言葉の意味を確かめたいとき、新しい言葉を足すとき |
| [docs/adr/README.md](docs/adr/README.md) | これまでの判断と、その理由 | 決まったことを変えたくなったとき、理由を確かめたいとき |
| [docs/ai-development.md](docs/ai-development.md) | AI 駆動開発の進め方と根拠、今後の懸念点 | 開発の進め方や、指示ファイルの書き方を変えるとき |
| [docs/voice-wake-constraints.md](docs/voice-wake-constraints.md) | 声かけで起動するための Android の制約 | ウェイクワード、マイク、常駐サービスを扱うとき |
| [docs/guides/api-key.md](docs/guides/api-key.md) | 会話に使う Claude の API キーの作り方と扱い方。アプリの設定画面からリンクする | API キーを用意するとき、作り直すとき |
| [docs/guides/device-test.md](docs/guides/device-test.md) | CI が作るデバッグ版の APK を実機に入れる手順と、署名の鍵のそろえ方 | 実機で試すとき |
| `docs/specs/` | 機能ごとの仕様書と、ボタンごとの番号を並べた[機能一覧](docs/specs/README.md) | その機能を作るとき、直すとき |
