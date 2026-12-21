package jp.oryourishu.bunshin

/** OCRで読めた1行。座標は元画面（キャプチャ全体）基準。 */
data class OcrLine(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
}

/**
 * ゲーム画面のレイアウト前提でOCR結果から相手カードだけを拾う。
 *
 * 公開画面（試合前）：相手の3枚は画面上段（およそ縦42〜66%）に横並び。
 * 自分の3枚はその下にあるので縦位置で除外する。
 * 対戦画面：相手の出したカードは右半分（およそ縦20〜52%）。
 * 自分の手札（下部）と自分のカード（左半分）は除外する。
 */
object ScreenParser {
    private data class Stat(val kind: Int, val value: Int, val line: OcrLine) // 0=攻撃 1=守備 2=速さ
    private data class Growth(val value: Int, val line: OcrLine)

    private fun normalize(s: String): String = s
        .map { c -> if (c in '０'..'９') '0' + (c - '０') else c }
        .joinToString("")
        .replace('＋', '+')
        .replace(" ", "")
        .replace("　", "")

    private val statRegex = Regex("(攻撃|守備|防御|速さ|速度)(\\d{1,2})")
    private val growthRegex = Regex("[+tT]([0-3])(?!\\d)")

    private fun kindOf(label: String): Int = when (label) {
        "攻撃" -> 0
        "守備", "防御" -> 1
        else -> 2
    }

    private fun stats(lines: List<OcrLine>): List<Stat> {
        val found = mutableListOf<Stat>()
        val labels = listOf("攻撃" to 0, "守備" to 1, "防御" to 1, "速さ" to 2, "速度" to 2)
        lines.forEach { line ->
            val text = normalize(line.text)
            labels.forEach { (label, kind) ->
                val idx = text.indexOf(label)
                if (idx < 0) return@forEach
                // ラベルの後ろにある最初の数字（アイコンやバー記号が混ざっても拾う）
                val after = text.substring(idx + label.length)
                val num = Regex("(\\d{1,2})").find(after)?.groupValues?.get(1)?.toIntOrNull()
                if (num != null && num <= 30) {
                    found.add(Stat(kind, num, line))
                } else {
                    // ラベルと数字が別要素に分かれた場合：同じ高さの右側にある数字だけの要素
                    val numLine = lines
                        .filter { it !== line && normalize(it.text).matches(Regex("\\d{1,2}")) }
                        .filter { kotlin.math.abs(it.centerY - line.centerY) < (line.bottom - line.top) * 1.5 }
                        .filter { it.left >= line.right - 8 }
                        .minByOrNull { it.left }
                    val v = numLine?.let { normalize(it.text).toIntOrNull() }
                    if (v != null && v <= 30) found.add(Stat(kind, v, line))
                }
            }
        }
        return found.distinctBy { Triple(it.kind, it.value, it.line.centerY / 10) }
    }

    private fun growths(lines: List<OcrLine>): List<Growth> = lines.flatMap { line ->
        growthRegex.findAll(normalize(line.text)).map { Growth(it.groupValues[1].toInt(), line) }
    }

    private fun cardFrom(group: List<Stat>, growth: Int): BattleCard? {
        val atk = group.firstOrNull { it.kind == 0 }?.value ?: return null
        val def = group.firstOrNull { it.kind == 1 }?.value ?: return null
        val spd = group.firstOrNull { it.kind == 2 }?.value ?: return null
        return BattleCard(atk, def, spd, growth)
    }

    /** 公開画面から相手の3枚を読む。読めた分だけ返す（3枚未満なら失敗扱いにできる）。 */
    fun parseReveal(lines: List<OcrLine>, width: Int, height: Int): List<BattleCard> {
        val inBand = stats(lines).filter { it.line.centerY in (height * 0.40).toInt()..(height * 0.67).toInt() }
        if (inBand.isEmpty()) return emptyList()

        // 横位置で3列にクラスタリング
        val clusters = mutableListOf<MutableList<Stat>>()
        inBand.sortedBy { it.line.centerX }.forEach { stat ->
            val cluster = clusters.lastOrNull()
            if (cluster == null ||
                stat.line.centerX - cluster.map { it.line.centerX }.average() > width * 0.16
            ) {
                clusters.add(mutableListOf(stat))
            } else {
                cluster.add(stat)
            }
        }

        val growthCandidates = growths(lines).filter {
            it.line.centerY in (height * 0.40).toInt()..(height * 0.56).toInt()
        }
        return clusters.mapNotNull { cluster ->
            val centerX = cluster.map { it.line.centerX }.average()
            // 育ちバッジはカード右上。列の中心より右で一番近いものを採用、無ければ+0
            val growth = growthCandidates
                .filter { kotlin.math.abs(it.line.centerX - centerX) < width * 0.17 }
                .minByOrNull { kotlin.math.abs(it.line.centerX - centerX) }
                ?.value ?: 0
            cardFrom(cluster, growth)
        }
    }

    /** 対戦画面から相手の出した1枚を読む。読めなければ null。 */
    fun parseBattle(lines: List<OcrLine>, width: Int, height: Int): BattleCard? {
        val inArea = stats(lines).filter {
            it.line.centerX > width * 0.50 &&
                it.line.centerY in (height * 0.18).toInt()..(height * 0.54).toInt()
        }
        if (inArea.isEmpty()) return null
        // 同じ種類が複数読めたら、カード下部のステータス欄らしい一番下のものを採る
        val picked = (0..2).mapNotNull { kind ->
            inArea.filter { it.kind == kind }.maxByOrNull { it.line.centerY }
        }
        // 育ちバッジはカード右上（縦36%より上）。リーダースキル文中の「+3」は下にあるので除外できる
        val growth = growths(lines)
            .filter { it.line.centerX > width * 0.55 && it.line.centerY < height * 0.37 }
            .maxByOrNull { it.line.centerX }
            ?.value ?: 0
        return cardFrom(picked, growth)
    }
}
