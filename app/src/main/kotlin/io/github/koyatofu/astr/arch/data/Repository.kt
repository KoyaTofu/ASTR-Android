package io.github.koyatofu.astr.arch.data

/**
 * Repository の土台。データは Repository 経由で公開する。
 *
 * 決まり：
 * - 読むものは `Flow` で公開し、変わったら流れ直すようにする。
 * - 書くものは `suspend` 関数にし、成功か理由つきの失敗を返す。
 * - 実装クラスには特徴を名前にする（例：`OfflineFirstXxxRepository`）。テスト用は `FakeXxxRepository`。
 */
interface Repository
