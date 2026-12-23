# 基本の会話の保存データ

[基本の会話](basic-conversation.md)で端末に保存するデータの形です。データベースの 3 つの表と、設定の項目を決めます。表の形を後から変えると移行の処理が要るので、作る前にここで決めます。

## 目次

- [1. 保存先](#1-保存先)
- [2. chat_sessions（会話セッション）](#2-chat_sessions会話セッション)
- [3. messages（議事録）](#3-messages議事録)
- [4. usage（使用量）](#4-usage使用量)
- [5. 設定](#5-設定)
- [6. API キーの暗号化](#6-api-キーの暗号化)

## 1. 保存先

| データ | 保存先 | Repository |
| --- | --- | --- |
| 会話セッションと議事録 | Room（`AstrDatabase`） | `ConversationRepository` |
| 使用量 | Room（`AstrDatabase`） | `UsageRepository` |
| 設定の値と API キー | DataStore | `SettingsRepository` |

表の形は `app/schemas/` に書き出し、リポジトリに入れます。表を変えたときに、前の形と比べて移行の処理を書くためです。

2〜5 章の表の書き方と名前の付け方は、[データの表の書き方](../rules/data-tables.md)に従います。

## 2. chat_sessions（会話セッション）

続けて話している往復のまとまりで、要約を共有する単位です。今は日の区切り（午前 4 時）で切り替えます。将来は「話は変わるけど」のように、話題でも切り替えます。

| キー | 項目名 | 列名 | 型 | 空 | 初期値 | ルール |
| --- | --- | --- | --- | --- | --- | --- |
| 主キー | 会話セッション ID | id | INTEGER | | 自動採番 | |
| 索引 | 会話日付 | session_date | TEXT | | – | 始めた日（4 時区切り）。1 日に複数あってよい。日記などで日ごとに集めるときに使う |
| | 開始日時 | started_at | INTEGER | | – | |
| | 終了日時 | ended_at | INTEGER | ○ | 空 | 空の行が、今続いている会話セッション。空の行は 1 つだけ |
| | 要約 | summary | TEXT | ○ | 空 | この会話セッションの議事録のうち、最初の行から「要約済み議事録 ID」の行までを、AI が短くまとめた文。AI に送るときは、その行までの代わりにこれを送る。ほかの会話セッションの話は入れない |
| | 要約済み議事録 ID | summarized_message_id | INTEGER | ○ | 空 | 要約に入れた最後の行の messages.id。この会話セッションの行だけを指す |

- 話すときは、今続いている会話セッションを使います。その会話日付が今日（4 時区切り）でなければ、終了日時を入れて閉じ、新しく始めます（TEST-CONV-33）。
- summary と summarized_message_id は、必ず一緒に書き換えます（TEST-CONV-30）。要約に入れた行を忘れたときは、一緒に空にします（TEST-MEM-21）。
- summarized_message_id は、同じ会話セッションの議事録の行を指します。そうでなければ、どちらも書き換えずに失敗を返します。

## 3. messages（議事録）

発言 1 つ、返事 1 つが、それぞれ 1 行です。

| キー | 項目名 | 列名 | 型 | 空 | 初期値 | ルール |
| --- | --- | --- | --- | --- | --- | --- |
| 主キー | 議事録 ID | id | INTEGER | | 自動採番 | |
| 外部キー、索引 1 | 会話セッション ID | session_id | INTEGER | | – | chat_sessions.id |
| 索引 1 | 作成日時 | created_at | INTEGER | | – | 発言した時刻。返事では、返事を待ち始めた時刻 |
| | 話者 | speaker | TEXT | | – | `USER`（ユーザー）か `AI`（双子）。話者が増えたら値を足す |
| | 入力種別 | input | TEXT | | – | `VOICE`（声）か `TEXT`（テキスト）。返事では、声の会話中だったか |
| | 本文 | text | TEXT | | – | 止めた返事も、届いた全文を入れる。返事待ちの間は空文字 |
| | 状態 | status | TEXT | | – | `PENDING`（返事待ち）、`OK`（成功）、`CUT`（途中で止まった）、`FAILED`（失敗） |
| | 失敗原因 | failure | TEXT | ○ | 空 | 状態が `FAILED` なら必ず入れる。`CUT` では、次の発言が来て止めたときなどに入れる。値は下の表 |
| | 添付有無 | has_attachments | INTEGER | | 0（なし） | 0 か 1。今は常に 0 |
| | 忘れた日時 | forgotten_at | INTEGER | ○ | 空 | 双子に頼んで忘れた時刻。入っている行は、AI に送らず、画面にも出さない（[記憶](memory.md)の F-027） |

- 索引 1 は（session_id、created_at）の組です。議事録はいつも「この会話セッションを時刻の順に」読むためです。
- 「返事待ち」の行は、返事を待ち始めたときに作ります。起動時にこれが残っていたら、予備の文と原因を入れて失敗で閉じます（TEST-CONV-29）。
- 失敗の行には必ず原因を入れ、成功の行には原因を入れません。そうでない書き換えは断ります。途中で止まった行には、原因があれば入れます。答えていない発言を、次の返事で見つけるためです。
- 返事の中身は、届いた文ごとではなく、返事が終わったときにまとめて書きます。書く回数を減らすためです。届いている途中の文は、会話の状態の方に持ちます。
- 添付の中身は、後で別の表に置きます。添付ありの印は、添付と同じトランザクションで立てます。印のない行は、添付の表を見に行かずに済みます。

失敗の原因は、[基本の会話](basic-conversation.md)の 5 章の表に合わせて、次の 9 つにします。

| 値 | 原因 |
| --- | --- |
| NO_NETWORK | ネットにつながらない |
| DEADLINE | 締め切りを過ぎた |
| UNAVAILABLE | AI の混雑、AI 側の不具合（429、529、5xx） |
| API_KEY_REJECTED | API キーが使えない（401、403） |
| NO_CREDIT | 残高がない（402） |
| SPEND_LIMIT | 月の上限に達した |
| BROKEN_RESPONSE | 返事の中身が壊れている |
| INTERRUPTED | 返事を待つ間にアプリが終了した |
| SUPERSEDED | 返事が届き終える前に、次の発言が来た |

## 4. usage（使用量）

AI を 1 回呼ぶごとに 1 行です。

| キー | 項目名 | 列名 | 型 | 空 | 初期値 | ルール |
| --- | --- | --- | --- | --- | --- | --- |
| 主キー | 使用量 ID | id | INTEGER | | 自動採番 | |
| 索引 | 呼び出し日時 | created_at | INTEGER | | – | |
| | 用途 | purpose | TEXT | | – | `CONVERSATION`（会話の返事）、`SUMMARY`（要約）、`PERSONALITY`（性格の土台を作る） |
| | モデル名 | model | TEXT | | – | 例：`claude-haiku-5-5` |
| | 入力トークン数 | input_tokens | INTEGER | | – | |
| | 出力トークン数 | output_tokens | INTEGER | | – | |
| | キャッシュ書き込みトークン数 | cache_write_tokens | INTEGER | | – | |
| | キャッシュ読み込みトークン数 | cache_read_tokens | INTEGER | | – | |
| | 費用 | cost_micro_usd | INTEGER | | – | 呼んだときの単価で計算する。100 万分の 1 ドル単位（1 ドルなら 1,000,000） |

- 索引は created_at です。今月の合計を、月の初め以後の行だけで数えるためです。
- 費用は、呼んだ時点の単価で計算して残します。後で単価やモデルを変えても、過去の分が変わらないようにするためです。
- 費用はドルで残し、画面に出すときにドル円レートで円にします。

## 5. 設定

DataStore に置きます。画面で変えられるのは、API キー、目安額、ドル円レート、[双子の設定と、声の外部送信](twin-profile.md)です。ほかは値として持ち、画面は後で足します。

「空」の列は、DataStore に値がないことを許すかです。値がなければ初期値を使います。

| 項目名 | キー名 | 型 | 空 | 初期値 | ルール |
| --- | --- | --- | --- | --- | --- |
| API キー初期化ベクトル | api_key_iv | TEXT | ○ | 空 | Base64。API キー暗号文と一緒に入れて一緒に消す |
| API キー暗号文 | api_key_data | TEXT | ○ | 空 | Base64。空なら API キーなし |
| モデル名 | model | TEXT | ○ | `claude-haiku-5-5` | |
| 入力単価 | price_input_micro_usd | INTEGER | ○ | 100,000 | 100 万トークンあたり、100 万分の 1 ドル単位（0.10 ドル） |
| 出力単価 | price_output_micro_usd | INTEGER | ○ | 500,000 | 同上（0.50 ドル） |
| キャッシュ書き込み単価 | price_cache_write_micro_usd | INTEGER | ○ | 125,000 | 同上（0.125 ドル） |
| キャッシュ読み込み単価 | price_cache_read_micro_usd | INTEGER | ○ | 10,000 | 同上（0.01 ドル） |
| 日区切り時刻 | day_boundary_hour | INTEGER | ○ | 4 | 0〜23 時 |
| 聞き取り無言締め切り | listen_silence_timeout_seconds | INTEGER | ○ | 10 | 秒 |
| 返事初文締め切り | reply_first_sentence_timeout_seconds | INTEGER | ○ | 10 | 秒 |
| 返事文間締め切り | reply_sentence_gap_timeout_seconds | INTEGER | ○ | 10 | 秒 |
| 返事全体締め切り | reply_timeout_seconds | INTEGER | ○ | 60 | 秒 |
| 声の返事最大トークン数 | reply_max_tokens_voice | INTEGER | ○ | 1,024 | |
| 文字の返事最大トークン数 | reply_max_tokens_text | INTEGER | ○ | 4,096 | |
| 直近履歴往復数 | recent_history_turns | INTEGER | ○ | 20 | 1 以上。要約せず原文のまま AI に送る往復の数 |
| 要約単位往復数 | summary_batch_turns | INTEGER | ○ | 10 | 1 以上。直近履歴往復数にこれを足した数になったら、古いこの数だけを要約に回す |
| 月間目安額 | monthly_budget_yen | INTEGER | ○ | 500 | 円。1〜1,000,000 |
| ドル円レート | usd_jpy_rate | INTEGER | ○ | 150 | 1 ドルあたりの円。1〜10,000 |
| 目安額 80% 通知済み年月 | budget_notice_80_year_month | TEXT | ○ | 空 | `2026-12` の形。同じ月には 2 回出さない |
| 目安額 100% 通知済み年月 | budget_notice_100_year_month | TEXT | ○ | 空 | 同上 |

- 単価は、2026 年 12 月の公式の料金表の値です。入力が 10 万トークンを超えると単価が上がりますが、ASTR はそこまで送らないので扱いません。
- キャッシュの書き込みは、5 分のキャッシュの単価（入力の 1.25 倍）です。

## 6. API キーの暗号化

- API キーは、Android Keystore の鍵（AES-GCM）で暗号化し、暗号文だけを DataStore に置きます。鍵そのものは、端末の外に出せません。
- 失敗の理由の文には、API キーを入れません。
- 設定のファイルが読めないときや壊れているときは、初期値に倒します。API キーも消えるので、入れ直してもらいます。
- テストでは、暗号化の部分をフェイクに差し替えます。Android Keystore は、パソコンの上のテストでは動かないためです。
