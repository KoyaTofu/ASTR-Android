# AI 駆動開発の進め方と根拠

このリポジトリで AI エージェント（主に Claude Code）とどう開発を進めるかを決めた資料です。人間向けで、エージェントの指示ファイルからは読み込みません。

調査日: 2026-12-15。各ツールの仕様は変わるので、見直すときは出典を確認し直してください。

## 結論

役割ごとにエージェントを分ける方式（PM・設計・実装・QA を別々のエージェントにする）は採りません。**1 つのセッションが「仕様 → 調査・計画 → 実装 → 検証」を通して行います。** レビューだけを別のコンテキストに任せ、マージは人間が決めます。

| 段階 | やること | 担当 |
| --- | --- | --- |
| 仕様 | Claude に質問してもらいながら要件を固め、`docs/specs/<機能名>.md` にする | 人間 + Claude |
| 調査・計画 | 新しいセッションで仕様書を渡し、プランモードで方針を確認する | Claude（人間が方針を確認） |
| 実装・検証 | テストとビルドが通るまで自分で直す。バグ修正は失敗テストから | Claude |
| レビュー | `reviewer` サブエージェントか `/code-review` で、仕様書と差分を照合する | 書いた本人ではないコンテキスト |
| 承認 | PR を読んでマージする | 人間 |

## なぜ役割分担型をやめるのか

- Claude Code 公式のベストプラクティスには、「もうやめてよい古い助言」の表があります。そこには次の 3 つが挙がっています。
  - サブエージェントに任せればより良い答えが出る
  - サブエージェントでコンテキストを節約する
  - CLAUDE.md にアーキテクチャやファイル構成を書く
- 同じタスクを別エージェントに渡しても、答えは良くなりません。良くなるのは、「書いた過程を見ていない目」によるレビューだけです。
- サブエージェントが役立つのは、次の 4 つとされています。並列化、長い出力をメインの会話から外すこと、独立したレビュー、ツール権限を絞ることです。どれもトークンを余分に使います。
- Agent Teams は、複数の Claude セッションをチームにする実験的機能です。調査、レビュー、競合する仮説でのデバッグなど、並列で探る価値がある作業に向きます。順番に進む作業や同じファイルの編集には、単一セッションかサブエージェントのほうが効果的とされています。
- Anthropic の記事「Building effective agents」も、単純な構成から始めるよう勧めています。複雑にするのは、効果がはっきりしたときだけです。

## 公式推奨から取り入れたこと

- **チェックを渡す**: Claude が自分で合否を判定できるコマンド（ビルド、テスト、Lint）を指示ファイルに書く。これが最も効果の大きい 1 行とされています。
- **仕様を先に作り、新しいセッションで実装する**: Claude にインタビューさせて仕様書を作る。そのファイルを、完了の定義とレビューの基準に使う。
- **例外のないルールは強制する**: 指示ファイルは「Claude が判断する」層で、守られる保証はありません。必ず守るべきことはフックや deny ルールにします。このリポジトリでは次の 2 つを設定しています。
  - `.claude/settings.json` で、署名鍵や `local.properties` の読み取りを禁止する。
  - Claude Code が応答を終える前に、Stop フック（`.claude/hooks/verify-build.sh`）が `./gradlew assembleDebug testDebugUnitTest lintDebug ktlintCheck` を実行する。失敗したら Claude に直させる（差し戻しは続けて 1 回まで）。ビルドに関わる変更がないとき、前回の成功から変化がないとき、SDK がない環境では実行しない。
- **指示ファイルは短く**: 1 ファイル 200 行以内を目安に、コードを読めば分かることは書かない。強調語で守らせようとしない。
- **手順はスキル、部分的なルールは `.claude/rules/`**: 毎回読み込まれる CLAUDE.md を重くしない。
- **並行作業は worktree かクラウドセッション**: 作業場所を分けて編集の衝突を防ぐ。
- **AGENTS.md を唯一の指示ファイルにする**: AGENTS.md は、Codex や Android Studio の Gemini も読みます。CLAUDE.md は `@AGENTS.md` の 1 行だけです。

## CLAUDE.md と AGENTS.md の使い分け

- 指示はすべて AGENTS.md に書き、CLAUDE.md は `@AGENTS.md` で読み込むだけにします。内容が 2 か所に分かれないので、ずれていきません。
- 最近の Claude Code は CLAUDE.md がなければ AGENTS.md を直接読みます。それでも CLAUDE.md を残すのは、AGENTS.md を直接読めない古いバージョンなどに備えるためです。公式ドキュメントも、この場合は `@AGENTS.md` の import を勧めています。
- シンボリックリンク（`ln -s AGENTS.md CLAUDE.md`）でも同じことができます。ただし Windows でクローンすると壊れることがあるため、import を使います。
- Claude Code 固有の設定は指示文ではなく `.claude/` に置きます。`settings.json`（読み取り禁止ルール、今後フック）、`agents/reviewer.md`（読み取り専用のレビュー用サブエージェント）、今後 `skills/` や `rules/` です。
- 個人の好みは `CLAUDE.local.md` に書けます。ただし、このファイルがあると Claude Code は AGENTS.md を直接読まなくなります。CLAUDE.md の import があるので本リポジトリでは問題ありません。

## 指示ファイルの書き方

AGENTS.md は毎回すべて読み込まれるので、エージェントが毎回必要とする指示だけを書きます。理由や経緯、人間向けの説明はこの資料や README に書きます。

- コードを読めば分かることは書かない。エージェントが同じ間違いを 2 回したとき、毎回同じ説明が必要なときに追記する。
- 1 ファイル 200 行以内を目安にする。古くなった記述や矛盾する記述は削除する。
- 強調（「重要」「必ず」の連発や大文字）で守らせようとしない。例外のないルールは CI やツールの設定（Claude Code なら `.claude/settings.json` の deny ルールやフック）で強制する。
- 手順の長い定型作業（リリースなど）はスキル（`.claude/skills/`）にする。
- 一部のファイルにだけ効くルールは、そのディレクトリの `AGENTS.md` か `.claude/rules/` に置く。

## 文書の書き方の根拠

AGENTS.md の「文書の書き方」は、2026-12-19 に人間が集めた 5 項目を調べて決めました。数値は人間が読みやすくするための目安で、機械的に守らせるものではありません。

| 項目 | 判断 | 理由 |
| --- | --- | --- |
| 1 文は 60 字以内 | 目安として採用 | 文化審議会の「公用文作成の考え方」に、50〜60 字ほどになったら読みにくくないか意識するとある。 |
| 途中で改行しない | 採用 | Markdown では段落内の改行が表示時に空白になり、日本語の文中に余計な空白が入ることがある。差分も読みにくくなる。 |
| 1 段落 3〜4 文で空行 | 目安として採用 | 人間が拾い読みしやすくなる。Markdown では空行がないと段落が分かれない。 |
| 見出しと箇条書き | 採用 | Claude Code の公式ドキュメントが、指示は見出しと箇条書きでまとめるほうが従いやすいとしている。 |
| 文字数 3000〜4000 字 | 採用しない | 仕様書や資料は内容によって必要な長さが違う。下限があると水増しを生む。上限は指示ファイルの 200 行と、話題ごとの分割で扱う。 |

元の情報には「AI の主述解析ミスを防ぐ」「AI の文脈が分断される」という理由も付いていました。ただし、これを裏付ける公式の資料は見つかりませんでした。そのため、採用の理由は人間の読みやすさと Markdown の表示に置いています。

2026-12-19 に、既存の文書もこの書き方に合わせました。出典の英語の題名など、言い換えられないものはそのままにしています。

## 人間が覚えておくと良い Claude Code の操作

- 新機能: 「仕様が固まるまで質問して `docs/specs/<機能名>.md` に書いて」と頼み、実装は新しいセッションで始める。
- 大きな変更はプランモード（Shift+Tab）で方針を確認してから進める。
- 関係のない作業に移るときは `/clear`。2 回直しても違うときも `/clear` して頼み直す。
- 実装後のレビューは「reviewer で仕様書と照合して」か `/code-review`。
- 並行作業は `claude -w <名前>`（worktree）かクラウドセッション。
- Agent Teams（実験的機能）は調査・レビュー・原因不明のバグの仮説検証に限って使う。

## Anthropic 社内の活用例から

Anthropic の各チームの使い方として、次のような例が紹介されています。上の進め方はこれらに合わせています。

- コードベースの把握や、新メンバーの立ち上げ
- テスト駆動開発
- テストを回しながら自律的に実装を繰り返すループ（最後に人間がレビュー）
- スクリーンショットやログを渡してのデバッグ
- 実装前のエッジケースの洗い出し

## 今後の懸念点

### ファイルが大きくなったときのコード生成の質

- 現状: コードの行数やファイルの大きさに上限は設けていません。Claude Code の公式ドキュメントにも行数の基準はありません。Android の Kotlin スタイルガイドが決めているのも、1 行 100 文字の上限だけです。
- 対策を考えるきっかけ: ファイルやクラスが大きくなり、生成されるコードの質や速度が落ちてきたと感じたとき。たとえば次のような様子が出たとき。
  - 同じ箇所の修正ミスが増える
  - 関係ない部分まで書き換える
  - 読み込みに時間がかかる
- 対策の候補:
  - detekt を導入し、既定値で検出する。基準は AGENTS.md に書かず、`./gradlew` のチェックと CI で強制する。既定値は次のとおり。
    - LongMethod 60 行、LargeClass 600 行、TooManyFunctions 11
    - LongParameterList 5（コンストラクタは 6）、NestedBlockDepth 4
  - 大きくなったファイルやクラスを分割する。必要ならモジュールに分け、モジュールごとに `AGENTS.md` を置く。
  - 一部のディレクトリにだけ効くルールを `.claude/rules/` に分け、毎回読み込まれる指示を軽く保つ。
- 2026-12-15 時点では何も導入していません。
- 2026-12-16 の雛形作成時も detekt は見送りました。最新の安定版 detekt 1.23.8 は Kotlin 2.0 系向けです。現在の Kotlin 2.4 での動作は保証されておらず、次の 2.0 はまだアルファ版です。
- 代わりに、Android Lint、Kotlin コンパイラ、ktlint、単体テストで検証します。Lint とコンパイラの警告はエラーとして扱います。CI では PR ごとに実行します。

## 出典

- [Best practices for Claude Code](https://code.claude.com/docs/en/best-practices)
- [How Claude remembers your project（CLAUDE.md と AGENTS.md）](https://code.claude.com/docs/en/memory)
- [Subagents](https://code.claude.com/docs/en/sub-agents)
- [Agent teams](https://code.claude.com/docs/en/agent-teams)
- [Configure permissions](https://code.claude.com/docs/en/permissions)
- [How Anthropic teams use Claude Code](https://claude.com/resources/articles/how-anthropic-teams-use-claude-code)
- [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents)
- [Using CLAUDE.md files](https://claude.com/resources/articles/using-claude-md-files)
- [AGENTS.md](https://agents.md/) / [Codex の AGENTS.md ガイド](https://learn.chatgpt.com/docs/agent-configuration/agents-md)
- [Android Studio: AGENTS.md でエージェントをカスタマイズ](https://developer.android.com/studio/gemini/agent-files)
- [Android アーキテクチャの推奨事項](https://developer.android.com/topic/architecture/recommendations)
- [公用文作成の考え方（文化審議会建議、2022 年）](https://www.bunka.go.jp/seisaku/bunkashingikai/kokugo/hokoku/pdf/93731901_01.pdf)
- [CommonMark Spec: Soft line breaks](https://spec.commonmark.org/0.31.2/#soft-line-breaks)
