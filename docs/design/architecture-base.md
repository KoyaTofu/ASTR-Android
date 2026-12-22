# ASTR 汎用アーキテクチャ

5 つの層を、コードの土台にする方法を決める文書です。土台は ASTR の機能を知らないので、他のアプリにも使えます。後半では、ASTR でこの土台を継承して作るクラスの見込みを示します。

## 目次

- [1. 目的と全体の設計との関係](#1-目的と全体の設計との関係)
- [2. 層ごとの土台クラスとファイル](#2-層ごとの土台クラスとファイル)
- [3. 土台クラスのコード](#3-土台クラスのコード)
- [4. 土台の弱点と対策](#4-土台の弱点と対策)
- [5. ASTR で継承して作るクラス](#5-astr-で継承して作るクラス)
- [6. 例外と新しいライブラリ](#6-例外と新しいライブラリ)

## 1. 目的と全体の設計との関係

層の分け方と処理の流れは、[全体の設計](architecture.md)で決めています。この文書は、それをクラスとファイルに落としたものです。

## 2. 層ごとの土台クラスとファイル

5 つの層それぞれに、土台となるクラスを用意します。土台は `arch` パッケージに置き、1 クラス 1 ファイルに分けます。各機能のクラスは土台を継承するだけで、次の 4 つがそろいます。

- 呼び出し元の種類
- 呼び出しを 1 つずつ処理する仕組み
- 状態の公開
- 呼び出しの記録

```mermaid
flowchart TD
    subgraph 土台["土台クラス（arch/）"]
        L1["1. 呼び出し元<br/>StateWatcher / AstrViewModel"] -- 下の層だけを使う --> L2["2. リモコン<br/>Remote"]
        L2 --> L3["3. 機能<br/>Feature#lt;S#gt;"]
        L3 --> L4["4. 部品<br/>StatefulCore#lt;S#gt;"]
        L4 --> L5["5. データ<br/>Repository"]
    end
    C1["TwinAgent・EventWatcher・各画面の ViewModel"] -. 継承 .-> L1
    C2["UserRemote・AiRemote・EventRemote"] -. 継承 .-> L2
    C3["AlarmFeature・QuietModeFeature など"] -. 継承 .-> L3
    C4["ModeController・MicrophoneGate など"] -. 継承 .-> L4
    C5["ConversationRepository など 4 つ"] -. 継承 .-> L5
```

リモコンと機能は、共通の型を使います。Caller（呼び出し元の種類）、Call（呼び出し 1 回分）、Receipt（受付票）、ConflictPolicy、CallLog です。

### ファイルの一覧

| 層 | ファイル | 中身 |
| --- | --- | --- |
| 1. 呼び出し元 | `arch/caller/StateWatcher.kt` | 状態を見てリモコンを押す仕組みの土台。見る状態と押すボタンを決めれば使える |
| 1. 呼び出し元 | `arch/caller/AstrViewModel.kt` | 画面の ViewModel の土台。UserRemote を持ち、受付票を画面の状態に変える |
| 2. リモコン | `arch/remote/Remote.kt` | リモコンの土台。押されるたびに Call を作り、機能を呼んで記録する |
| 2. リモコン | `arch/remote/Caller.kt` | 呼び出し元の種類（ユーザー、AI、イベント） |
| 2. リモコン | `arch/remote/Call.kt` | 呼び出し 1 回分（呼び出し元の種類、操作の名前、入力、時刻、きっかけの Call） |
| 2. リモコン | `arch/remote/Receipt.kt` | 受付票（実行した・断った・確認が要る・失敗した） |
| 2. リモコン | `arch/remote/CallLog.kt` | 直近の呼び出しと受付票の記録。件数に上限を持つ |
| 3. 機能 | `arch/feature/Feature.kt` | 機能の土台。状態の公開と、1 つずつ処理する窓口を持つ。状態は全部成功か全部取り消しで更新する |
| 3. 機能 | `arch/feature/ConflictPolicy.kt` | ぶつかったときの決まり。既定は全体の設計の 5 章のとおりで、機能ごとに差し替えられる |
| 4. 部品 | `arch/core/StatefulCore.kt` | 状態を持つ部品の土台（モード、マイク、音声認識など）。状態を持たないものは継承しない |
| 5. データ | `arch/data/Repository.kt` | Repository の土台。読むのは Flow、書くのは suspend 関数、という決まりを表す |

土台のうち、Android に頼るのは `AstrViewModel` だけです。それ以外は Kotlin だけで書きます。そのため、端末なしの単体テストで確かめられます。

文書で「部品」と呼ぶ層は、コードでは core と呼びます。パッケージは `arch/core/` と `core/`、土台は `StatefulCore` です。

## 3. 土台クラスのコード

主な 3 つの土台を、コードで示します。4 章の対策を入れた形です。細かい書き方は、実装するときに詰めます。

### リモコン（Remote）

具体的なリモコンのボタンは、必ず `press` を通して機能を呼びます。呼び出し元の種類と記録は、ここで必ず付きます。機能で何が起きても、受付票を返して記録します。

```kotlin
// arch/remote/Remote.kt　リモコンの土台
abstract class Remote(
    private val caller: Caller,
    private val log: CallLog,
    private val clock: Clock,
) {
    protected suspend fun <T> press(
        action: String,
        input: Any? = null,
        cause: Call? = null, // 見張りが押すときは、きっかけになった Call
        send: suspend (Call) -> Receipt<T>,
    ): Receipt<T> {
        val call = Call(caller, action, input, clock.now(), cause)
        val receipt = if (call.depth > MAX_CHAIN) {
            Receipt.Rejected("連鎖が深すぎる")
        } else {
            try {
                send(call)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Receipt.Failed(e)
            }
        }
        log.record(call, receipt)
        return receipt
    }

    companion object {
        const val MAX_CHAIN = 3 // 目安。実装時に調整する
    }
}

// arch/remote/Call.kt　呼び出し 1 回分
data class Call(
    val caller: Caller,
    val action: String,
    val input: Any?, // 記録と重複の判定にだけ使う
    val at: Instant,
    val cause: Call? = null,
) {
    val depth: Int = (cause?.depth ?: -1) + 1
}

// 例：AI リモコンのボタン 1 つ。機能には型の付いた値をそのまま渡す
class AiRemote(private val quietMode: QuietModeFeature, log: CallLog, clock: Clock) :
    Remote(Caller.Ai, log, clock) {
    suspend fun startQuietMode(until: Instant?) =
        press("quiet_mode.start", until) { call -> quietMode.start(call, until) }
}
```

### 機能（Feature）

機能は、呼び出しを 1 つずつ処理します。仕事中に来た呼び出しは、`waitTimeout` だけ待っても空かなければ断ります。下書きの状態で処理し、「実行した」のときだけ本物の状態に反映します。途中で失敗しても、状態が中途半端に残りません。

例外は、`publish()` で出した途中の状態です。待っている間の「確認中」や、使えなかった原因のように、終わる前や失敗でも見せたいときにだけ使います。失敗したら、最後に `publish()` した状態が残ります。`publish()` で「〇〇中」を出した機能は、どう終わっても `finally` で元に戻します。

```kotlin
// arch/feature/Feature.kt　機能の土台
abstract class Feature<S>(
    initial: S,
    private val clock: Clock,
    private val policy: ConflictPolicy = ConflictPolicy.Default,
) {
    private val mutex = Mutex()
    private val _changes = MutableStateFlow(Change(initial, cause = null))

    // 状態と、それを変えた Call。見張りはこれを見る
    val changes: StateFlow<Change<S>> = _changes.asStateFlow()
    private val recent = ArrayDeque<Call>()

    protected suspend fun <T> handle(
        call: Call,
        body: suspend Draft<S>.() -> Receipt<T>,
    ): Receipt<T> {
        // 同じ機能の中から呼ぶと止まるので、待たずに失敗を返す
        if (this in (coroutineContext[Holding]?.features ?: emptySet())) {
            return Receipt.Failed(IllegalStateException("機能の中から同じ機能を呼んだ"))
        }
        var locked = false
        try {
            // 仕事中なら、少しだけ待って断る。鍵を受け取った直後の時間切れでも、鍵を返し忘れない
            withTimeoutOrNull(policy.waitTimeout) {
                mutex.lock()
                locked = true
            }
            if (!locked) return Receipt.Rejected("実行中")
            return withContext(Holding.add(coroutineContext, this)) {
                forgetOld()
                policy.check(call, recent)?.let { return@withContext it }
                val draft = Draft(_changes.value.state) { commit(it, call) }
                val receipt = try {
                    withTimeout(policy.timeout) { draft.body() }
                } catch (e: TimeoutCancellationException) {
                    Receipt.Failed(e)
                } catch (e: CancellationException) {
                    // 本当に止められたときだけ通す。部品から漏れたものは失敗にする
                    currentCoroutineContext().ensureActive()
                    Receipt.Failed(e)
                } catch (e: Exception) {
                    Receipt.Failed(e)
                }
                if (receipt is Receipt.Done) {
                    commit(draft.state, call)
                    recent.addLast(call)
                }
                receipt
            }
        } finally {
            if (locked) mutex.unlock()
        }
    }

    // 状態が本当に変わったときだけ知らせる
    private fun commit(state: S, call: Call) {
        if (state != _changes.value.state) _changes.value = Change(state, cause = call)
    }

    // 決まりの判定に要る分だけ残す
    private fun forgetOld() {
        val limit = clock.now() - policy.window
        while (recent.isNotEmpty() && recent.first().at < limit) recent.removeFirst()
        while (recent.size >= policy.maxRecent) recent.removeFirst()
    }
}
```

`Holding` は、今どの機能を処理中かを、コルーチンに覚えさせておくものです。`body` の中で使ってよいのは、下書きと部品だけです。リモコンや他の機能は呼びません。

`changes` は、状態の中身が変わったときだけ更新します。「実行した」でも中身が同じなら、見張りは起こしません。`Change` は呼び出しごとに別の値になるので、比べないと空振りでも見張りが動くためです。状態 `S` は、中身で比べられる data class にします。

上限の値は、機能ごとに `ConflictPolicy` で決めます。

| 値 | 意味 | 既定（目安） |
| --- | --- | --- |
| `window` | 決まりの判定で振り返る時間 | 5 分 |
| `maxRecent` | 振り返る呼び出しの件数の上限 | 32 件 |
| `timeout` | 1 回の処理の時間の上限 | 5 秒 |
| `waitTimeout` | 前の仕事が終わるのを待つ時間の上限。過ぎたら断る | 1 秒 |

アラームと時間割の機能、聞かないモードの機能、窓口係は、`waitTimeout` を 10 秒にします。前の仕事の上限（5 秒）より長いので、前の仕事が 1 つなら断られません。それでも断られたら、押した側がもう一度押します。

双子の設定の機能は、API キーの確認に 10 秒まで待つので、`timeout` を 15 秒にします。今のコードは 20 秒と 30 秒で、確かめられなくても「実行した」を返します。土台のコードを直す PR で合わせます。使えなかった原因は、`publish()` で状態に出してから「失敗した」を返します。

CallLog の件数の上限と、連鎖の深さの上限（`MAX_CHAIN`）は、アプリ全体で 1 つです。CallLog の上限は、Hilt で作るときに渡します。

イベントから高い頻度で呼ばれる機能は、上限を上げるより先に、見張りの側で呼ぶ回数を減らします。例えば、センサーの値は変化が大きいときだけ押します。上限を上げても、古い呼び出しが押し出される速さが変わるだけだからです。

### 見張り（StateWatcher）

見張りは、状態が変わったときだけ動きます。見る状態と、そのとき押すボタンを書くだけで使えます。

```kotlin
// arch/caller/StateWatcher.kt　呼び出し元（見張り）の土台
abstract class StateWatcher<R : Remote>(
    protected val remote: R,
    private val scope: CoroutineScope, // SupervisorJob を持つアプリ全体のスコープ
    private val report: (Throwable) -> Unit,
) {
    abstract fun start()

    // 1 回の失敗で見張りが止まらないようにする
    protected fun <T> watch(flow: Flow<T>, onChange: suspend (T) -> Unit) {
        scope.launch {
            flow.distinctUntilChanged().collect { value ->
                try {
                    onChange(value)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    report(e)
                }
            }
        }
    }
}

// 例：寝る時間になったら、夜の整理を始める
class EventWatcher(...) : StateWatcher<EventRemote>(...) {
    override fun start() {
        watch(quietMode.changes) { change ->
            if (change.state.sleepStarted) remote.startNightReview(cause = change.cause)
        }
    }
}
```

Android の Service や BroadcastReceiver は、Android のクラスを継承する必要があります。そのため土台を継承せず、StateWatcher を継承したクラスを中に持って動かします（委譲）。

## 4. 土台の弱点と対策

外部のレビューで、土台の弱点が挙がりました。どれも、最初の案のコードに当てはまるものでした。3 章のコードは、対策を入れた後の形です。

### 致命的な 4 点

| 懸念 | 当てはまるか | 対策 |
| --- | --- | --- |
| ① `recent` がたまり続ける | 当てはまる。古い呼び出しを捨てていなかった | 決まりの判定に要る時間（`policy.window`）より古いものを捨てる。件数にも上限を置く。CallLog も件数に上限を置く |
| ② 見張り同士の無限ループ | 当てはまる。A を見て B を変え、B を見て A を変えると止まらない | Call に「きっかけの Call」を持たせ、連鎖の深さを数える。深さが上限を超えたら断り、記録に残す |
| ③ 見張りの中の例外で、見張りが止まる | 当てはまる。例外 1 回で、その見張りは二度と動かない | 1 回ごとに例外を受け止め、記録して見張りを続ける。スコープは SupervisorJob を持つものにし、他の見張りを巻き込まない |
| ④ `Mutex` の再入で止まる | 決まりを守れば起きないが、破ったときに止まるのが危ない | 同じ機能の中からの呼び出しを見つけたら、待たずに失敗を返す。処理の時間にも、順番を待つ時間にも上限を付ける |

③ と同じ考えで、リモコンと機能も例外を受け止めます。例外は「失敗した」の受付票に変えて、記録に残します。全体の設計の「結果は成功か理由つきの失敗で返す」と同じです。

キャンセル（`CancellationException`）だけは受け止めずに通します。受け止めると、画面を閉じたときなどに処理が止まらなくなるためです。

### 受け入れる弱点

| 弱点 | 判断 |
| --- | --- |
| 定型のコードが増える | 受け入れる。すべての操作を記録するための代金。機能を分野ごとに大きくまとめるので、数は増えすぎない |
| 処理の流れを追いにくい | 対策あり。記録に「きっかけの Call」が残るので、なぜ状態が変わったかを記録からたどれる |
| `input: Any?` の型 | 受け入れる。機能には型の付いた値をそのまま渡すので、機能の中で型を変換しない。`input` は記録と重複の判定にだけ使う |

### テストで確かめること

土台のテストで確かめる項目です。テストコードの各テストのコメントに、同じ番号を書きます。番号の付け方は[テストの方針](../rules/testing.md)に従います。

TEST-ARCH-01〜07 は、上の弱点への対策を確かめるものです。TEST-ARCH-08 以降は、3 章の土台が約束するほかの振る舞いです。TEST-ARCH-15〜18 は、土台のコードを直す PR で足します。

| 番号 | 確かめること |
| --- | --- |
| TEST-ARCH-01 | `recent` が、件数の上限（`maxRecent`）と振り返る時間（`window`）を超えて残らない |
| TEST-ARCH-02 | CallLog が、件数の上限を超えて増えない |
| TEST-ARCH-03 | 見張り同士が呼び合っても、連鎖の深さの上限で止まる |
| TEST-ARCH-04 | 見張りの中で例外が出ても、次の変化でまた動く |
| TEST-ARCH-05 | 機能の中から同じ機能を呼んでも止まらず、失敗が返る |
| TEST-ARCH-06 | 処理が時間の上限を超えたら、`publish()` していない変更を捨てて失敗が返る |
| TEST-ARCH-07 | 中身の変わらない「実行した」では、`changes` が変わらず、見張りが動かない |
| TEST-ARCH-08 | 「実行した」のときだけ状態に反映し、失敗したら `publish()` していない変更を捨てる |
| TEST-ARCH-09 | 同時に呼ばれても、中で混ざらず 1 つずつ処理する |
| TEST-ARCH-10 | 本当のキャンセルは通し、部品から漏れたキャンセルは「失敗した」にする |
| TEST-ARCH-11 | リモコンは、呼び出し元の種類を付けて機能を呼び、例外も含めて受付票を記録する |
| TEST-ARCH-12 | ぶつかったときの既定の決まり（全体の設計の 5 章）に従う |
| TEST-ARCH-13 | 画面の ViewModel が、受付票を画面の状態に変える |
| TEST-ARCH-14 | 状態を持つ部品が、状態を `StateFlow` で公開する |
| TEST-ARCH-15 | 仕事中に来た呼び出しは、`waitTimeout` を過ぎたら「断った」になり、状態を変えない |
| TEST-ARCH-16 | `waitTimeout` の間に前の仕事が終われば、断られずに実行される |
| TEST-ARCH-17 | 待つ締め切りと鍵の受け取りが重なっても、次の呼び出しが動く |
| TEST-ARCH-18 | `publish()` した状態は、処理の途中で見え、その後に失敗しても残る |

## 5. ASTR で継承して作るクラス

試作で作る範囲の、主なクラスです。中身は各機能の仕様で決め、名前もそのとき変えてかまいません。この設計の要は、リモコン、進行役、聞かないモードを守る 2 つ（MicrophoneGate と ModeController）です。

```mermaid
flowchart TD
    subgraph 窓口係
        FD["TwinFrontDesk（名前は案）"]
    end
    subgraph 呼び出し元
        VM[画面と ViewModel]
        TA[TwinAgent]
        VS[AstrVoiceService]
        AL[AlarmReceiver]
        EW[EventWatcher]
    end
    subgraph リモコン
        UR[UserRemote]
        AR[AiRemote]
        ER[EventRemote]
        CR[Caller / Receipt / CallLog]
    end
    subgraph 機能
        F2[QuietModeFeature]
        F3[AlarmFeature]
        F4[MemoryFeature]
        F5[TwinProfileFeature]
    end
    subgraph 部品
        K1[LlmClient / PromptBuilder]
        K2[SpeechToText / SpeechOutput]
        K3[MicrophoneGate / ModeController]
        K4[ExactAlarmScheduler / TimetableCalculator / AlarmRinger]
        K5[AstrNotifier / NetworkMonitor]
    end
    subgraph データ
        D1[Conversation / Memory / Timetable / Settings Repository]
        D2["AstrDatabase（Room） / DataStore"]
    end
    FD -- 言葉と返事 --- TA
    VM -- 会話のボタン --> FD
    FD -- 使う --> K2
    FD -- 使う --> K3
    FD -- 議事録 --> D1
    呼び出し元 -- 押す --> リモコン
    リモコン -- 呼び出し元の種類つきで呼ぶ --> 機能
    機能 -- 使う --> 部品
    機能 -- 使う --> データ
    機能 -. 状態を見る .-> 呼び出し元
```

矢印は、上の層から下の層への「使う」だけです。点線は、呼び出し元が機能と部品の状態を見るところです。窓口係は 5 つの層の外にあり、リモコンも機能も呼びません（[全体の設計](architecture.md)の 3 章）。

### 層ごとのクラス

括弧の中の番号は、[ユースケース一覧](usecases.md)のユースケース（UC）と、[コア部品一覧](core-parts.md)の部品（C）の番号です。

| 層 | クラス | 役割 |
| --- | --- | --- |
| 呼び出し元 | 各画面と ViewModel | 状態を表示し、機能のボタンが押されたら UserRemote を押す。会話のボタンでは窓口係を直接呼ぶ。権限の確認画面もここから出す |
| 呼び出し元 | TwinAgent | 進行役（AI を使って会話を進める役）。窓口係の状態を見て新しい発言に気づき、LLM に考えさせて返事を待つ。道具は AiRemote から押し、返事は窓口係に渡す |
| 呼び出し元 | AstrVoiceService | 常駐サービス（C3-5）。声の会話の間、画面を閉じても窓口係が動き続けられるようにする |
| 呼び出し元 | AlarmReceiver | 受信口。アラーム、タイマー、スヌーズなら、まず AlarmRinger で音を鳴らし、その後で EventRemote を押す。ほかの時刻の出来事と通知の操作では、EventRemote を押すだけ |
| 呼び出し元 | EventWatcher | 状態の変化を見張り、機能を連動させる |
| 窓口係 | TwinFrontDesk（名前は案） | 声と文字を受け、返事を読み上げて見せる。動作状態、議事録、返事待ちの締め切りを持つ（UC1、UC4-1） |
| リモコン | UserRemote / AiRemote / EventRemote | 呼び出し元の種類ごとの入口。AiRemote は LLM に渡す道具の説明も作る（T-1 の説明だけは TwinAgent が足す） |
| リモコン | Caller / Receipt / CallLog | 呼び出し元の種類、受付票、直近の呼び出しの記録 |
| 機能 | QuietModeFeature | 聞かないモードの開始・終了・時間割（UC6） |
| 機能 | AlarmFeature | アラーム、タイマー、この日だけの変更、鳴った記録、止める操作（UC5） |
| 機能 | MemoryFeature | 記憶の保存・検索・修正・削除と、その確認待ち（UC4） |
| 機能 | TwinProfileFeature | 双子の名前・象徴・話し方と、初回の設定（UC2、UC3） |
| 部品 | LlmClient / PromptBuilder | LLM を呼ぶ。双子への指示を組み立てる（C1-1、C1-2）。LlmClient は後で端末内の AI に差し替えられるようにする |
| 部品 | SpeechToText / SpeechOutput | 声を文字に、文字を声にする。音の出口も持つ（C2-1〜C2-3、C2-5） |
| 部品 | MicrophoneGate | マイクを開けられる唯一の場所。モードを直接見て、聞かないモード中は開かない（C2-4） |
| 部品 | ModeController | 通常・聞かない・話せないの状態と優先順位（C3-1） |
| 部品 | AlarmRinger（名前は案） | アプリに入れた機械音を、アラーム用の音量で鳴らす・止める。音が「なし」ならバイブだけにする。鳴っている間は専用の常駐サービスで動く。鳴っているかの状態を持つ（C2-5） |
| 部品 | ExactAlarmScheduler / TimetableCalculator | 正確な時刻に起こす。時間割と例外日から次の時刻を計算する（C3-2、C3-3） |
| 部品 | AstrNotifier / NetworkMonitor | ASTR 自身の通知と、ネットの接続状態（C5-4、C3-7） |
| データ | ConversationRepository | 会話の議事録 |
| データ | MemoryRepository | ユーザー情報、日記、その更新履歴 |
| データ | TimetableRepository | アラーム、聞かないモード、就寝の時間割と例外日。1 つの週間時間割にまとめる |
| データ | SettingsRepository | 双子の設定、同意、初回設定が終わったか |
| データ | AstrDatabase / DataStore | 実際の保存先。表のあるデータは Room、小さな設定は DataStore に置く |

### 機能と窓口係が使うもの

| 機能と窓口係 | 使う部品 | 使うデータ |
| --- | --- | --- |
| 窓口係（TwinFrontDesk） | SpeechOutput、MicrophoneGate（SpeechToText 経由）、ModeController（見るだけ） | ConversationRepository、SettingsRepository（秒数などの設定の値） |
| QuietModeFeature | ModeController、ExactAlarmScheduler、TimetableCalculator | TimetableRepository |
| AlarmFeature | AlarmRinger（止める、状態を見る）、ExactAlarmScheduler、TimetableCalculator、AstrNotifier | TimetableRepository |
| MemoryFeature | なし | MemoryRepository、ConversationRepository |
| TwinProfileFeature | LlmClient（API キーの確認だけ） | SettingsRepository |

## 6. 例外と新しいライブラリ

### 呼び出し元が部品を直接使う例外

例外は 2 つだけです。

1 つ目は、TwinAgent が LlmClient と PromptBuilder を直接使うことです。LLM に考えさせること自体は、アプリの状態を変えないためです。結果を機能に反映するときは、必ず AiRemote を通します。

2 つ目は、AlarmReceiver が AlarmRinger を直接使い、機械音を鳴らすことです。タイマーとスヌーズも同じです。機能が処理中でも、すぐ鳴らすためです（D-46）。次の決まりで作ります。

- 鳴らすのに要る情報（アラームの番号、音を出すかバイブだけか）は、Android に登録するときに一緒に渡す。鳴らす時に保存データを読まない。
- 音はアプリに入れておく。情報が読めないときは、既定の音で鳴らす。
- 鳴っているかどうかは AlarmRinger の状態が正で、AlarmFeature はそれを見る。
- 取り消しと同時に時刻が来たら、鳴らす側に倒す。
- モードは見ない。どのモードでも同じように鳴らす。
- 鳴っている間は、声の会話とは別の、アラーム専用の常駐サービスで鳴らし続ける。正確なアラームからなら、アプリを開いていなくても常駐サービスを始められる（[Android の決まり](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)）。

スマホの電源が切れているときと、正確なアラームの権限がないときは、この形でも鳴らせません。権限がないことは、画面で案内します。

窓口係は呼び出し元の層ではなく、声の部品を直接使います。状態の持ち方は機能の土台（`Feature`）と同じにし、1 つずつ処理して状態を公開します。リモコンは通らず、画面の ViewModel と進行役が直接呼びます。

### 新しく使うライブラリの予定

- **Room と DataStore**：どちらも Android 公式です。保存データの暗号化（C4-2）の方法は「記憶」の仕様で決めます。
- **LLM の呼び出し**：Koog や各社の SDK を使うかは、「基本の会話」の仕様で決めます。

どれも、追加するときに PR で理由を書きます。
