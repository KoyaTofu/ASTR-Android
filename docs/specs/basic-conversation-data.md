# 基本の会話の保存データ

[基本の会話](basic-conversation.md)で端末に保存するデータの形です。データベースの 3 つの表と、設定の項目を決めます。表の形を後から変えると移行の処理が要るので、作る前にここで決めます。

## 目次

- [1. 保存先](#1-保存先)
- [2. conversations（会話）](#2-conversations会話)
- [3. messages（議事録）](#3-messages議事録)
- [4. usage（使用量）](#4-usage使用量)
- [5. 設定](#5-設定)
- [6. API キーの暗号化](#6-api-キーの暗号化)

## 1. 保存先

| データ | 保存先 | Repository |
| --- | --- | --- |
| 会話と議事録 | Room（`AstrDatabase`） | `ConversationRepository` |
| 使用量 | Room（`AstrDatabase`） | `UsageRepository` |
| 設定の値と API キー | DataStore | `SettingsRepository` |

表の形は `app/schemas/` に書き出し、リポジトリに入れます。表を変えたときに、前の形と比べて移行の処理を書くためです。

### 表の見方

2〜5 章の表は、次の列で書きます。

| 列 | 中身 |
| --- | --- |
| 項目名 | 日本語の名前（論理名） |
| 列名 | データベースや DataStore での名前（物理名） |
| 型 | `INTEGER`、`TEXT` など、保存するときの型 |
| 空 | 空（NULL）を許すか。○ なら許す |
| 初期値 | 何も入れなかったときの値。– はなし（必ず入れる） |
| ルール | 入れる値の想定、キー、守る決まり |

時刻は 1970 年からのミリ秒、日付は `2026-12-20` の形の文字で保存します。種類（決まった値のどれか）は、値の名前を文字で保存します。

## 2. conversations（会話）

1 日に 1 行です。日の区切り（午前 4 時）を過ぎると、次の日の行になります。

| 項目名 | 列名 | 型 | 空 | 初期値 | ルール |
| --- | --- | --- | --- | --- | --- |
| 会話の番号 | id | INTEGER | | 自動 | 主キー。1 から自動で振る |
| 日付 | day | TEXT | | – | どの日の会話か（4 時区切り）。一意で、同じ日は 1 行だけ |
| 要約 | summary | TEXT | ○ | 空 | 古い往復の要約。まだ要約していなければ空 |
| 要約した範囲 | summarized_until | INTEGER | ○ | 空 | 要約に入れた最後の議事録の番号。同じ会話の行だけを指す |
| 作った時刻 | created_at | INTEGER | | – | 行を作った時刻 |

- summary と summarized_until は、必ず一緒に書き換えます（TEST-CONV-30）。
- summarized_until は、同じ会話の議事録の行を指します。そうでなければ、どちらも書き換えずに失敗を返します。

## 3. messages（議事録）

発言 1 つ、返事 1 つが、それぞれ 1 行です。

| 項目名 | 列名 | 型 | 空 | 初期値 | ルール |
| --- | --- | --- | --- | --- | --- |
| 行の番号 | id | INTEGER | | 自動 | 主キー。1 から自動で振る |
| 会話の番号 | conversation_id | INTEGER | | – | conversations の id を指す（外部キー） |
| 時刻 | created_at | INTEGER | | – | 発言した時刻。返事では、返事を待ち始めた時刻 |
| 話し手 | speaker | TEXT | | – | `USER`（ユーザー）か `TWIN`（双子） |
| 入力の種類 | input | TEXT | | – | `VOICE`（声）か `TEXT`（テキスト）。返事では、声の会話中だったか |
| 中身 | text | TEXT | | – | 止めた返事も、届いた全文を入れる。返事待ちの間は空文字 |
| 状態 | status | TEXT | | – | `PENDING`（返事待ち）、`OK`（成功）、`CUT`（途中で止まった）、`FAILED`（失敗） |
| 失敗の原因 | failure | TEXT | ○ | 空 | 状態が `FAILED` のときだけ入れる。値は下の表 |
| 添付あり | has_attachments | INTEGER | | 0（なし） | 0 か 1。今は常に 0 |
| 終わりのあいさつ | farewell | TEXT | ○ | 空 | T-1 で終えた返事だけに入る。`SLEEP`（寝る）か `NOT_SLEEP`（寝ない） |

- 索引は（conversation_id、created_at）です。議事録はいつも「この会話を時刻の順に」読むためです。
- 「返事待ち」の行は、返事を待ち始めたときに作ります。起動時にこれが残っていたら、予備の文と原因を入れて失敗で閉じます（TEST-CONV-29）。
- 失敗の行には必ず原因を入れ、失敗でない行には原因を入れません。そうでない書き換えは断ります。
- 返事の中身は、届いた文ごとではなく、返事が終わったときにまとめて書きます。書く回数を減らすためです。届いている途中の文は、会話の状態の方に持ちます。
- 添付の中身は、後で別の表に置きます。添付ありの印は、添付と同じトランザクションで立てます。印のない行は、添付の表を見に行かずに済みます。

失敗の原因は、[基本の会話](basic-conversation.md)の 5 章の表に合わせて、次の 8 つにします。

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

## 4. usage（使用量）

AI を 1 回呼ぶごとに 1 行です。

| 項目名 | 列名 | 型 | 空 | 初期値 | ルール |
| --- | --- | --- | --- | --- | --- |
| 行の番号 | id | INTEGER | | 自動 | 主キー。1 から自動で振る |
| 時刻 | created_at | INTEGER | | – | AI を呼んだ時刻 |
| 目的 | purpose | TEXT | | – | `CONVERSATION`（会話の返事）、`SUMMARY`（要約）、`API_KEY_CHECK`（API キーの確認） |
| モデル | model | TEXT | | – | 使ったモデルの名前。例：`claude-haiku-5-5` |
| 入力 | input_tokens | INTEGER | | – | 入力のトークン数。0 以上 |
| 出力 | output_tokens | INTEGER | | – | 出力のトークン数。0 以上 |
| キャッシュの書き込み | cache_write_tokens | INTEGER | | – | キャッシュに書き込んだトークン数。0 以上 |
| キャッシュの読み込み | cache_read_tokens | INTEGER | | – | キャッシュから読み込んだトークン数。0 以上 |
| 費用 | cost_micro_usd | INTEGER | | – | そのときの単価で計算した費用。100 万分の 1 ドル単位（1 ドルなら 1,000,000） |

- 索引は created_at です。今月の合計を、月の初め以後の行だけで数えるためです。
- 費用は、呼んだ時点の単価で計算して残します。後で単価やモデルを変えても、過去の分が変わらないようにするためです。
- 費用はドルで残し、画面に出すときに換算率で円にします。

## 5. 設定

DataStore に置きます。画面で変えられるのは、今は API キー、目安額、換算率だけです。ほかは値として持ち、画面は後で足します。

「空」の列は、DataStore に値がないことを許すかです。値がなければ初期値を使います。

| 項目名 | キー名 | 型 | 空 | 初期値 | ルール |
| --- | --- | --- | --- | --- | --- |
| API キー（初期化ベクトル） | api_key_iv | TEXT | ○ | 空 | 暗号化に使った値（Base64）。API キーと一緒に入れて一緒に消す |
| API キー（暗号文） | api_key_data | TEXT | ○ | 空 | 暗号化した API キー（Base64）。空なら API キーなし |
| モデル | model | TEXT | ○ | `claude-haiku-5-5` | Messages API に渡すモデルの名前 |
| 単価：入力 | price_input_micro_usd | INTEGER | ○ | 100,000 | 100 万トークンあたり、100 万分の 1 ドル単位（0.10 ドル） |
| 単価：出力 | price_output_micro_usd | INTEGER | ○ | 500,000 | 同上（0.50 ドル） |
| 単価：キャッシュの書き込み | price_cache_write_micro_usd | INTEGER | ○ | 125,000 | 同上（0.125 ドル） |
| 単価：キャッシュの読み込み | price_cache_read_micro_usd | INTEGER | ○ | 10,000 | 同上（0.01 ドル） |
| 日の区切り | day_boundary_hour | INTEGER | ○ | 4 | 0〜23 時 |
| 無言で聞くのをやめるまで | silence_timeout_seconds | INTEGER | ○ | 10 | 秒 |
| 最初の文の締め切り | first_sentence_timeout_seconds | INTEGER | ○ | 10 | 秒 |
| 文の間の締め切り | sentence_gap_timeout_seconds | INTEGER | ○ | 10 | 秒 |
| 全体の締め切り | reply_timeout_seconds | INTEGER | ○ | 60 | 秒 |
| 返事の長さの上限（声の会話中） | max_tokens_voice | INTEGER | ○ | 1,024 | トークン数 |
| 返事の長さの上限（それ以外） | max_tokens_text | INTEGER | ○ | 4,096 | トークン数 |
| そのまま送る往復数 | raw_turns | INTEGER | ○ | 20 | 1 以上 |
| まとめる往復数 | fold_turns | INTEGER | ○ | 10 | 1 以上。そのまま送る往復数がこれを足した数になったら、古いこの数だけを要約に回す |
| 月の目安額 | monthly_budget_yen | INTEGER | ○ | 500 | 円 |
| 換算率 | yen_per_usd | INTEGER | ○ | 150 | 1 ドルあたりの円 |
| 80% の知らせを出した月 | budget_notice_80_month | TEXT | ○ | 空 | `2026-12` の形。同じ月には 2 回出さない |
| 100% の知らせを出した月 | budget_notice_100_month | TEXT | ○ | 空 | 同上 |

- 単価は、2026 年 12 月の公式の料金表の値です。入力が 10 万トークンを超えると単価が上がりますが、ASTR はそこまで送らないので扱いません。
- キャッシュの書き込みは、5 分のキャッシュの単価（入力の 1.25 倍）です。

## 6. API キーの暗号化

- API キーは、Android Keystore の鍵（AES-GCM）で暗号化し、暗号文だけを DataStore に置きます。鍵そのものは、端末の外に出せません。
- 失敗の理由の文には、API キーを入れません。
- 設定のファイルが読めないときや壊れているときは、初期値に倒します。API キーも消えるので、入れ直してもらいます。
- テストでは、暗号化の部分をフェイクに差し替えます。Android Keystore は、パソコンの上のテストでは動かないためです。
