package io.github.lockzen.model

import java.util.Calendar
import java.util.TimeZone

data class ZenQuote(
    val text: String,
    val author: String = "",
    val category: QuoteCategory
) {
    fun formattedAuthor(): String = if (author.isBlank()) "" else "— $author"

    fun formattedSingleLine(): String =
        if (author.isBlank()) text else "$text — $author"
}

/**
 * Curated completely offline quote & classical poetry library for LockZen.
 * Zero network permissions or runtime downloads required.
 */
object ZenQuotes {

    const val DIVIDER_DECORATION = "── ✦ ──"

    val DEFAULT_CUSTOM_SAMPLE = """
        心如明镜，物来则应 — 禅语
        保持热爱，奔赴山海
        Stillness is where clarity lives. — Lao Tzu
    """.trimIndent()

    /** 50 curated classical Chinese poetry lines with attributions. */
    val POETRY_QUOTES: List<ZenQuote> = listOf(
        ZenQuote("山高月小，水落石出", "苏轼", QuoteCategory.POETRY),
        ZenQuote("星垂平野阔，月涌大江流", "杜甫", QuoteCategory.POETRY),
        ZenQuote("行到水穷处，坐看云起时", "王维", QuoteCategory.POETRY),
        ZenQuote("明月松间照，清泉石上流", "王维", QuoteCategory.POETRY),
        ZenQuote("空山新雨后，天气晚来秋", "王维", QuoteCategory.POETRY),
        ZenQuote("人闲桂花落，夜静春山空", "王维", QuoteCategory.POETRY),
        ZenQuote("独坐幽篁里，弹琴复长啸", "王维", QuoteCategory.POETRY),
        ZenQuote("大漠孤烟直，长河落日圆", "王维", QuoteCategory.POETRY),
        ZenQuote("采菊东篱下，悠然见南山", "陶渊明", QuoteCategory.POETRY),
        ZenQuote("一蓑烟雨任平生", "苏轼", QuoteCategory.POETRY),
        ZenQuote("回首向来萧瑟处，也无风雨也无晴", "苏轼", QuoteCategory.POETRY),
        ZenQuote("人间有味是清欢", "苏轼", QuoteCategory.POETRY),
        ZenQuote("莫听穿林打叶声，何妨吟啸且徐行", "苏轼", QuoteCategory.POETRY),
        ZenQuote("小舟从此逝，江海寄余生", "苏轼", QuoteCategory.POETRY),
        ZenQuote("人生如逆旅，我亦是行人", "苏轼", QuoteCategory.POETRY),
        ZenQuote("水光潋滟晴方好，山色空蒙雨亦奇", "苏轼", QuoteCategory.POETRY),
        ZenQuote("清风徐来，水波不兴", "苏轼", QuoteCategory.POETRY),
        ZenQuote("醉后不知天在水，满船清梦压星河", "唐温如", QuoteCategory.POETRY),
        ZenQuote("落霞与孤鹜齐飞，秋水共长天一色", "王勃", QuoteCategory.POETRY),
        ZenQuote("疏影横斜水清浅，暗香浮动月黄昏", "林逋", QuoteCategory.POETRY),
        ZenQuote("晚来天欲雪，能饮一杯无", "白居易", QuoteCategory.POETRY),
        ZenQuote("绿蚁新醅酒，红泥小火炉", "白居易", QuoteCategory.POETRY),
        ZenQuote("春风得意马蹄疾，一日看尽长安花", "孟郊", QuoteCategory.POETRY),
        ZenQuote("长风破浪会有时，直挂云帆济沧海", "李白", QuoteCategory.POETRY),
        ZenQuote("云想衣裳花想容，春风拂槛露华浓", "李白", QuoteCategory.POETRY),
        ZenQuote("举杯邀明月，对影成三人", "李白", QuoteCategory.POETRY),
        ZenQuote("孤帆远影碧空尽，唯见长江天际流", "李白", QuoteCategory.POETRY),
        ZenQuote("浮生若梦，为欢几何", "李白", QuoteCategory.POETRY),
        ZenQuote("欲买桂花同载酒，终不似，少年游", "刘过", QuoteCategory.POETRY),
        ZenQuote("蓦然回首，那人却在，灯火阑珊处", "辛弃疾", QuoteCategory.POETRY),
        ZenQuote("我见青山多妩媚，料青山见我应如是", "辛弃疾", QuoteCategory.POETRY),
        ZenQuote("稻花香里说丰年，听取蛙声一片", "辛弃疾", QuoteCategory.POETRY),
        ZenQuote("锦瑟无端五十弦，一弦一柱思华年", "李商隐", QuoteCategory.POETRY),
        ZenQuote("何当共剪西窗烛，却话巴山夜雨时", "李商隐", QuoteCategory.POETRY),
        ZenQuote("苔痕上阶绿，草色入帘青", "刘禹锡", QuoteCategory.POETRY),
        ZenQuote("沉舟侧畔千帆过，病树前头万木春", "刘禹锡", QuoteCategory.POETRY),
        ZenQuote("晴空一鹤排云上，便引诗情到碧霄", "刘禹锡", QuoteCategory.POETRY),
        ZenQuote("荷风送香气，竹露滴清响", "孟浩然", QuoteCategory.POETRY),
        ZenQuote("野旷天低树，江清月近人", "孟浩然", QuoteCategory.POETRY),
        ZenQuote("春水碧于天，画船听雨眠", "韦庄", QuoteCategory.POETRY),
        ZenQuote("青箬笠，绿蓑衣，斜风细雨不须归", "张志和", QuoteCategory.POETRY),
        ZenQuote("春潮带雨晚来急，野渡无人舟自横", "韦应物", QuoteCategory.POETRY),
        ZenQuote("曲径通幽处，禅房花木深", "常建", QuoteCategory.POETRY),
        ZenQuote("山光悦鸟性，潭影空人心", "常建", QuoteCategory.POETRY),
        ZenQuote("万籁此都寂，但余钟磬音", "常建", QuoteCategory.POETRY),
        ZenQuote("不畏浮云遮望眼，自缘身在最高层", "王安石", QuoteCategory.POETRY),
        ZenQuote("春风又绿江南岸，明月何时照我还", "王安石", QuoteCategory.POETRY),
        ZenQuote("墙角数枝梅，凌寒独自开", "王安石", QuoteCategory.POETRY),
        ZenQuote("山重水复疑无路，柳暗花明又一村", "陆游", QuoteCategory.POETRY),
        ZenQuote("落红不是无情物，化作春泥更护花", "龚自珍", QuoteCategory.POETRY)
    )

    /** 24 minimalist Chinese zen short sentences. */
    val ZEN_QUOTES: List<ZenQuote> = listOf(
        ZenQuote("心静自然凉，意定万物明", "", QuoteCategory.ZEN),
        ZenQuote("慢下来，风会告诉你方向", "", QuoteCategory.ZEN),
        ZenQuote("一念放下，万般自在", "", QuoteCategory.ZEN),
        ZenQuote("与其追光，不如成为光", "", QuoteCategory.ZEN),
        ZenQuote("繁华落尽见真淳", "", QuoteCategory.ZEN),
        ZenQuote("凡心所向，素履以往", "", QuoteCategory.ZEN),
        ZenQuote("知足常乐，静水流深", "", QuoteCategory.ZEN),
        ZenQuote("不念过往，不畏将来", "", QuoteCategory.ZEN),
        ZenQuote("日日是好日，步步生清风", "", QuoteCategory.ZEN),
        ZenQuote("见自己，见天地，见众生", "", QuoteCategory.ZEN),
        ZenQuote("少即是多，静即是力", "", QuoteCategory.ZEN),
        ZenQuote("留白，是给灵魂呼吸的余地", "", QuoteCategory.ZEN),
        ZenQuote("顺其自然，尽力而为", "", QuoteCategory.ZEN),
        ZenQuote("听风听雨，皆是当下", "", QuoteCategory.ZEN),
        ZenQuote("于喧嚣中守一隅清欢", "", QuoteCategory.ZEN),
        ZenQuote("山海自有归期，风雨自有相逢", "", QuoteCategory.ZEN),
        ZenQuote("保持热爱，奔赴山海", "", QuoteCategory.ZEN),
        ZenQuote("温和而坚定，自由而克制", "", QuoteCategory.ZEN),
        ZenQuote("宁静致远，淡泊明志", "", QuoteCategory.ZEN),
        ZenQuote("眼中有星辰，心中有山海", "", QuoteCategory.ZEN),
        ZenQuote("万物皆有裂痕，那是光照进来的地方", "", QuoteCategory.ZEN),
        ZenQuote("此时此刻，便是良辰", "", QuoteCategory.ZEN),
        ZenQuote("行稳致远，久久为功", "", QuoteCategory.ZEN),
        ZenQuote("内心丰盈者，独行也如众", "", QuoteCategory.ZEN)
    )

    /** 22 concise English philosophy & minimalism quotes. */
    val PHILOSOPHY_QUOTES: List<ZenQuote> = listOf(
        ZenQuote("Stillness is where clarity lives.", "Lao Tzu", QuoteCategory.PHILOSOPHY),
        ZenQuote("Simplicity is the ultimate sophistication.", "Leonardo da Vinci", QuoteCategory.PHILOSOPHY),
        ZenQuote("The obstacle is the way.", "Marcus Aurelius", QuoteCategory.PHILOSOPHY),
        ZenQuote("Less, but better.", "Dieter Rams", QuoteCategory.PHILOSOPHY),
        ZenQuote("Nature does not hurry, yet everything is accomplished.", "Lao Tzu", QuoteCategory.PHILOSOPHY),
        ZenQuote("Silence is a source of great strength.", "Lao Tzu", QuoteCategory.PHILOSOPHY),
        ZenQuote("Act without expectation.", "Lao Tzu", QuoteCategory.PHILOSOPHY),
        ZenQuote("We suffer more often in imagination than in reality.", "Seneca", QuoteCategory.PHILOSOPHY),
        ZenQuote("Luck is what happens when preparation meets opportunity.", "Seneca", QuoteCategory.PHILOSOPHY),
        ZenQuote("To be everywhere is to be nowhere.", "Seneca", QuoteCategory.PHILOSOPHY),
        ZenQuote("Know thyself.", "Socrates", QuoteCategory.PHILOSOPHY),
        ZenQuote("The unexamined life is not worth living.", "Socrates", QuoteCategory.PHILOSOPHY),
        ZenQuote("Happiness depends upon ourselves.", "Aristotle", QuoteCategory.PHILOSOPHY),
        ZenQuote("Excellence is not an act, but a habit.", "Aristotle", QuoteCategory.PHILOSOPHY),
        ZenQuote("What we think, we become.", "Gautama Buddha", QuoteCategory.PHILOSOPHY),
        ZenQuote("Peace comes from within. Do not seek it without.", "Gautama Buddha", QuoteCategory.PHILOSOPHY),
        ZenQuote("Be like water making its way through cracks.", "Bruce Lee", QuoteCategory.PHILOSOPHY),
        ZenQuote("Quiet minds cannot be perplexed or frightened.", "Robert Louis Stevenson", QuoteCategory.PHILOSOPHY),
        ZenQuote("He who has a why to live can bear almost any how.", "Friedrich Nietzsche", QuoteCategory.PHILOSOPHY),
        ZenQuote("Waste no more time arguing what a good person should be. Be one.", "Marcus Aurelius", QuoteCategory.PHILOSOPHY),
        ZenQuote("Stay hungry, stay foolish.", "Steve Jobs", QuoteCategory.PHILOSOPHY),
        ZenQuote("In the midst of chaos, there is also opportunity.", "Sun Tzu", QuoteCategory.PHILOSOPHY)
    )

    private val AUTHOR_SPLIT_REGEX = Regex("\\s*(?:——|—|--)\\s*")

    /**
     * Parses user newline-separated custom quotes. Supports optional author suffix separated by `—`, `——`, or `--`.
     */
    fun parseCustomQuotes(raw: String): List<ZenQuote> {
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { line ->
                val match = AUTHOR_SPLIT_REGEX.find(line)
                if (match != null && match.range.first > 0 && match.range.last < line.lastIndex) {
                    val body = line.substring(0, match.range.first).trim()
                    val author = line.substring(match.range.last + 1).trim()
                    if (body.isNotEmpty()) {
                        ZenQuote(body, author, QuoteCategory.CUSTOM)
                    } else {
                        ZenQuote(line, "", QuoteCategory.CUSTOM)
                    }
                } else {
                    ZenQuote(line, "", QuoteCategory.CUSTOM)
                }
            }
            .toList()
    }

    /**
     * Returns the effective non-empty quote pool for a category.
     * If [QuoteCategory.CUSTOM] is selected but the user has not added any quotes yet, falls back gracefully to [POETRY_QUOTES].
     */
    fun getPool(category: QuoteCategory, customRaw: String = ""): List<ZenQuote> {
        return when (category) {
            QuoteCategory.POETRY -> POETRY_QUOTES
            QuoteCategory.ZEN -> ZEN_QUOTES
            QuoteCategory.PHILOSOPHY -> PHILOSOPHY_QUOTES
            QuoteCategory.CUSTOM -> {
                val parsed = parseCustomQuotes(customRaw)
                if (parsed.isNotEmpty()) parsed else POETRY_QUOTES
            }
            QuoteCategory.MIXED -> {
                val custom = parseCustomQuotes(customRaw)
                POETRY_QUOTES + ZEN_QUOTES + PHILOSOPHY_QUOTES + custom
            }
        }
    }

    /**
     * Selects the active quote according to [category] and [policy].
     *
     * - [RotationPolicy.FIXED_FIRST]: Always displays the user's first custom quote when available,
     *   otherwise falls back to the first quote of the selected pool.
     * - [RotationPolicy.SCREEN_ON]: Advances deterministically by [screenOnCount] modulo pool size.
     * - [RotationPolicy.HOURLY]: Deterministic hourly bucket based on local wall-clock epoch hour.
     * - [RotationPolicy.DAILY]: Deterministic daily bucket based on local wall-clock epoch day.
     */
    fun selectQuote(
        category: QuoteCategory,
        policy: RotationPolicy,
        customRaw: String = "",
        nowEpochMillis: Long = System.currentTimeMillis(),
        screenOnCount: Int = 0,
        timeZoneOffsetMillis: Int = TimeZone.getDefault().getOffset(nowEpochMillis)
    ): ZenQuote {
        val pool = getPool(category, customRaw)
        if (pool.isEmpty()) {
            return POETRY_QUOTES.first()
        }

        return when (policy) {
            RotationPolicy.FIXED_FIRST -> {
                val custom = parseCustomQuotes(customRaw)
                if (custom.isNotEmpty()) custom.first() else pool.first()
            }
            RotationPolicy.SCREEN_ON -> {
                val index = Math.floorMod(screenOnCount, pool.size)
                pool[index]
            }
            RotationPolicy.HOURLY -> {
                val hourBucket = Math.floorDiv(nowEpochMillis + timeZoneOffsetMillis.toLong(), 3_600_000L)
                val index = Math.floorMod(hourBucket, pool.size.toLong()).toInt()
                pool[index]
            }
            RotationPolicy.DAILY -> {
                val dayBucket = Math.floorDiv(nowEpochMillis + timeZoneOffsetMillis.toLong(), 86_400_000L)
                val index = Math.floorMod(dayBucket, pool.size.toLong()).toInt()
                pool[index]
            }
        }
    }

    fun selectQuote(
        config: LockZenConfig,
        nowEpochMillis: Long = System.currentTimeMillis(),
        screenOnCount: Int = 0,
        timeZoneOffsetMillis: Int = TimeZone.getDefault().getOffset(nowEpochMillis)
    ): ZenQuote = selectQuote(
        category = config.quoteCategory,
        policy = config.rotationPolicy,
        customRaw = config.customQuotesRaw,
        nowEpochMillis = nowEpochMillis,
        screenOnCount = screenOnCount,
        timeZoneOffsetMillis = timeZoneOffsetMillis
    )

    private val WEEKDAYS_ZH = arrayOf("", "周日", "周一", "周二", "周三", "周四", "周五", "周六")

    /**
     * Formats the optional subtle status badge above/below the quote.
     */
    fun formatBadgeText(
        style: BadgeStyle,
        nowEpochMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        return when (style) {
            BadgeStyle.NONE -> ""
            BadgeStyle.DIVIDER -> DIVIDER_DECORATION
            BadgeStyle.DATE_WEEKDAY -> {
                val cal = Calendar.getInstance(timeZone).apply { timeInMillis = nowEpochMillis }
                val month = cal.get(Calendar.MONTH) + 1
                val day = cal.get(Calendar.DAY_OF_MONTH)
                val dow = cal.get(Calendar.DAY_OF_WEEK).coerceIn(1, 7)
                "${month}月${day}日 · ${WEEKDAYS_ZH[dow]}"
            }
        }
    }
}
