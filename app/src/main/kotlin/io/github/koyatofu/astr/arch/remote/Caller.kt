package io.github.koyatofu.astr.arch.remote

/** 呼び出し元の種類。リモコンごとに 1 つ決まり、機能はこれを見てぶつかったときの扱いを決める。 */
enum class Caller {
    /** ユーザー本人の操作（画面、声、テキスト）。 */
    User,

    /** 進行役（AI）が道具として押したもの。 */
    Ai,

    /** 時刻や端末の出来事、状態の見張りが押したもの。 */
    Event
}
