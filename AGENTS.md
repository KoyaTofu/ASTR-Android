# AGENTS.md

## アプリ概要

ASTR は AI と意思疎通するためのアプリ。名前は Artificial Symbolic Twin Relationship の略。AI と双子のように共存する関係を意識している。

- 基本はハンズフリーの音声でやり取りし、必要なときは画面も使う。
- スマホがスリープ中でも、アプリを開いていなくても、声をかければ応答できることを目指す。

## 言語

- ユーザーへの返答、仕様書、PR の説明、コミットメッセージの本文は日本語で書く。
- コード中の識別子は英語で書く。

## 文書の書き方

仕様書、`docs/` の資料、指示ファイル、README、PR の説明に適用する。

- 1 文は 60 字程度までを目安にする。長くなったら、句点や接続詞で分けるか、長い修飾部を別の文にする。コード、URL、表の中は数えない。
- 文や段落の途中で改行しない。1 つの段落は 1 行に書く。
- 1 段落は 3〜4 文（200 字程度）までにし、段落の間には空行を入れる。
- 見出しと箇条書きで構造を示す。手順は番号付きリスト、比較は表にする。
- 決まった設計は `docs/design/`、「やるなら、こうする」という将来の方針は `docs/future/`、判断の理由は `docs/adr/`（1 件 1 ファイル。`README.md` の一覧にも足す）に書く。`docs/future/` は今のコードの根拠にしない。
- 進め方と書き方の決まりは `docs/rules/`、仕様書は `docs/specs/`、人が行う手順は `docs/guides/` に置く。`docs/` の直下には `README.md` だけを置く。
- 文書を足す、移す、消す、題名を変えるときは、`docs/README.md` の対応表も同じ PR で直す。判断の記録だけは `docs/adr/README.md` に足す。
- 文書全体の長さは決めない。長くなった資料は話題ごとにファイルを分ける。
- データベース、設定、受け渡すデータの表は、`docs/rules/data-tables.md` の列と名前の付け方で書く。

## 開発の進め方

人は「何を作るか」を決め、エージェントは「どう作るか」を受け持つ。人はコードを読まない。

新機能や、利用者から見える振る舞いを変える作業の前に、`docs/rules/alignment.md` を読んで従う。先に認識合わせシートを人と合わせ、仕様書に写してから作る。小さな修正では不要。仕様書には、受け入れ条件、守ることの一覧、テストすべきケースの表も書く。

- **約束を守る**: 人が決めたもの（`docs/rules/alignment.md` の 1 章の 9 つ、合わせ終わった認識合わせシートの全体、`docs/rules/glossary.md`、`docs/adr/`）を勝手に変えない。変えたいときは提案する。
- **困ったら相談・提案する**: 判断できないことと、人の受け持ちに響きそうなことは、作業を止めて相談する。
- **バグは再現から直す**: まずバグを再現する失敗テストを書く。
- **別の目でレビューする**: 仕様書と差分の照合は、実装した本人ではない新しいコンテキストが行う。別セッションか `.claude/agents/reviewer.md` を使う。
- **マージの条件を守る**: 画面のない PR は、CI とレビュー役が通ればエージェントがマージする。次の 2 つは、人の OK を得てからマージする。
  - 画面や動きが変わる PR。人が実機で確かめる。
  - アプリ全体の 5 つの文書（`docs/rules/alignment.md` の 1 章）、保存データの形、権限、新しいライブラリ、お金に関わる変更。認識合わせシートか PR で OK を得る。
- **人の操作に手を出さない**: リリース、署名鍵、ストアに関わる操作は人が行う。
- **台帳を直す**: 機能、コア部品、ユースケースを足したり変えたりしたら、`docs/design/ledger.md` も同じ PR で直す。
- **言葉をそろえる**: `docs/rules/glossary.md` の意味で使う。新しい言葉は人と決めてから用語集に足す。
- **指摘を残す**: 人の指摘は、用語集、指示ファイルなどの決まり、`docs/adr/` のどれかに書く。
- **PR を小さくする**: 1 つの PR では 1 つの目的だけを扱う。変更は 400 行程度を目安にし、文書とコードは分ける。`main` から切ったブランチで作業し、`main` に直接コミットしない。
- **完了を報告する**: スマホでできるようになったことの単位でまとめる。実行したコマンドと結果、実行できなかったチェックも書く。

## 技術スタック

- コードは Kotlin だけ、画面は Jetpack Compose だけで書く。XML レイアウトは追加しない。
- `targetSdk` は Google Play の要件に合わせて最新にする。
- 注釈処理に kapt を使わない。`org.jetbrains.kotlin.android` プラグインも適用しない。
- 依存関係は `gradle/libs.versions.toml` に集約し、ビルドスクリプトにバージョンを直書きしない。

## コマンド

| 目的 | コマンド |
| --- | --- |
| ビルド | `./gradlew assembleDebug` |
| 単体テスト | `./gradlew testDebugUnitTest` |
| 1 クラスだけテスト | `./gradlew testDebugUnitTest --tests "<完全修飾クラス名>"` |
| 端末テスト（要エミュレータ） | `./gradlew connectedDebugAndroidTest` |
| Lint | `./gradlew lintDebug` |
| 書式チェック / 自動整形 | `./gradlew ktlintCheck` / `./gradlew ktlintFormat` |
| 台帳の対応チェック | `python3 scripts/check_ledger.py` |

完了前に `./gradlew assembleDebug testDebugUnitTest lintDebug ktlintCheck` と `python3 scripts/check_ledger.py` を通す。

- Lint とコンパイラの警告は、`@Suppress`、`tools:ignore`、Lint のベースラインで黙らせず、原因を直す。どうしても抑制するときは理由をコメントと PR に書く。

## アーキテクチャ規約

アプリのコードを変える前に、`docs/design/architecture.md` を読んで従う。各層のクラスは `arch/` の土台クラスを継承する。クラスを足すときは、例外も含めて `docs/design/architecture-base.md` を読む。

読んだうえで、次は必ず守る。

- 機能は必ずリモコンから呼ぶ。機能から画面・進行役・他の機能・リモコンを呼ばない。
- 機能と部品の処理は、成功か理由つきの失敗を返す。待つものには締め切りを付ける。
- 聞かないモード中にマイクを開けないことを、窓口係と `MicrophoneGate` の 2 か所で確かめる。モードが分からないときも開けない。
- アラームは、受信口が部品を直接動かして鳴らす。機能の順番、AI、ネットを待たない。鳴らすべきか分からないときは鳴らす。

Android の作り方は[公式のアーキテクチャ推奨事項](https://developer.android.com/topic/architecture/recommendations)に従う。加えて次を守る。

- UseCase の層は作らない。
- ViewModel から UI へ一度きりのイベントを送らない。状態として表し、UI が処理したら ViewModel に知らせる。
- ViewModel に `Context` などライフサイクルを持つ型を渡さない。`AndroidViewModel` は使わない。
- Compose では `collectAsStateWithLifecycle()` で状態を集める。
- インターフェースの実装クラスに `Impl` を付けない。`OfflineFirstXxxRepository` のように特徴を名前にする。テスト用は `FakeXxxRepository`。

## 音声の常時待ち受け

ウェイクワード、マイク、常駐サービス、アシスタント設定に関わる作業の前に `docs/design/voice-wake-constraints.md` を読む。OS の制約が強く、一般的な実装方法がそのままでは動かない。

## テスト

- モックよりフェイクを使う。Repository はインターフェースにして、テストでは `FakeXxx` に差し替える。
- ViewModel のテストでは `StateFlow` の値を検証し、`kotlinx-coroutines-test` の `runTest` を使う。
- テストを無効化したり消したりして通さない。
- テストを書く前に `docs/rules/testing.md` を読み、種類、置き場所、番号、コメントの書き方を合わせる。

## セキュリティ

- API キー、署名鍵（`*.jks` / `*.keystore`）、`keystore.properties`、`local.properties`、`google-services.json` の機密値をコミットしない。読む必要もない。
- 新しい権限（`<uses-permission>`）や新しいライブラリを追加するときは、理由を PR に書く。

## 参照

- developer.android.com のページは URL 末尾に `.md` を付けると Markdown で取得できる。
- ライブラリのバージョンや API は変わりやすいので、記憶ではなく公式ドキュメントで確認する。

## 指示ファイル

- 指示はこのファイルに書く。`CLAUDE.md` は `@AGENTS.md` の 1 行だけにし、書き足さない。
- 一部のディレクトリだけのルールは、そのディレクトリの `AGENTS.md` に書く。
- 指示ファイルを編集するときは、`docs/rules/ai-development.md` の「指示ファイルの書き方」に従う。
