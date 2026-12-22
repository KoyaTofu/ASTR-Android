package io.github.koyatofu.astr.data.settings

import kotlin.time.Instant

/** 双子の名前、話し方、性格。決めていないものは null か [Politeness.NONE]。 */
data class TwinProfile(
    val name: String? = null,
    val color: TwinColor = TwinColor.WHITE,
    val shape: TwinShape = TwinShape.CIRCLE,
    val politeness: Politeness = Politeness.NONE,
    val dialect: String? = null,
    /** 双子が利用者を呼ぶ呼び方。 */
    val callMe: String? = null,
    /** 返し方の好み。1 つの文で持つ。 */
    val replyNote: String? = null,
    val answers: PersonalityAnswers = PersonalityAnswers(),
    /** 性格の土台。[answers] を変えたら null に戻す。 */
    val personality: String? = null
)

/** 性格の 3 つの質問への答え。0〜2 の選択肢の番号で、答えていなければ null。 */
data class PersonalityAnswers(
    val worry: Int? = null,
    val tempo: Int? = null,
    val disagreement: Int? = null
) {
    val all: List<Int?> get() = listOf(worry, tempo, disagreement)
    val isEmpty: Boolean get() = all.all { it == null }
}

/** はじめての設定の進み具合。 */
data class SetupProgress(
    val consentedAt: Instant? = null,
    val doneAt: Instant? = null,
    val introducedAt: Instant? = null
) {
    /** 設定を終えていて、最初のあいさつがまだ。 */
    val awaitsIntroduction: Boolean get() = doneAt != null && introducedAt == null
}

/** 双子の色。値の名前を文字で保存する。 */
enum class TwinColor { WHITE, BLUE, GREEN, YELLOW, PINK, PURPLE }

/** 双子の形。値の名前を文字で保存する。 */
enum class TwinShape { CIRCLE, SQUARE, DIAMOND, LEAF }

/** 口調。値の名前を文字で保存する。 */
enum class Politeness {
    /** 決めない。 */
    NONE,
    POLITE,

    /** タメ口。 */
    CASUAL
}
