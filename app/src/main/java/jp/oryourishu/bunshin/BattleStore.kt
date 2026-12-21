package jp.oryourishu.bunshin

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** デッキ登録で入力するのはデッキ名とカード名12枚だけ。 */
data class Deck(val name: String, val cards: List<String>)

/**
 * 相手カード1枚。名前ではなくステータスで登録する。
 * コスト = 攻撃 + 防御 + スピード - 育ち（+）
 */
data class BattleCard(val atk: Int, val def: Int, val spd: Int, val growth: Int) {
    val cost: Int get() = atk + def + spd - growth

    /** 一番高いステータスで分類。同率が2つ以上あればバランス。 */
    val type: String
        get() {
            val m = maxOf(atk, def, spd)
            return when {
                listOf(atk, def, spd).count { it == m } > 1 -> "バランス"
                m == atk -> "攻撃"
                m == def -> "防御"
                else -> "スピード"
            }
        }

    fun label(): String = "$type $atk/$def/$spd +$growth ・ Cost $cost"

    fun toJson(): JSONObject = JSONObject()
        .put("atk", atk).put("def", def).put("spd", spd).put("growth", growth)

    companion object {
        fun fromJson(o: JSONObject): BattleCard = BattleCard(
            o.optInt("atk"), o.optInt("def"), o.optInt("spd"), o.optInt("growth", 3)
        )
    }
}

/** 相手が使ったカード1件。revealIndex >= 0 なら初期公開3枚のうちの1枚。 */
data class UsedEntry(val card: BattleCard, val revealIndex: Int = -1) {
    fun toJson(): JSONObject = JSONObject()
        .put("card", card.toJson()).put("revealIndex", revealIndex)

    companion object {
        fun fromJson(o: JSONObject): UsedEntry = UsedEntry(
            BattleCard.fromJson(o.getJSONObject("card")), o.optInt("revealIndex", -1)
        )
    }
}

data class BattleState(
    val deckName: String = "",
    val ownCards: List<String> = emptyList(),
    val ownUsed: Set<Int> = emptySet(),
    val reveal: List<BattleCard> = emptyList(),
    val used: List<UsedEntry> = emptyList(),
    val active: Boolean = false,
) {
    val spent: Int get() = used.sumOf { it.card.cost }
    val remaining: Int get() = MAX_COST - spent
    val revealTotal: Int get() = reveal.sumOf { it.cost }
    val usedOtherCost: Int get() = used.filter { it.revealIndex < 0 }.sumOf { it.card.cost }

    /** 初期公開3枚を除いた、まだ見えていないカード分の残り予算。 */
    val unseenBudget: Int get() = MAX_COST - revealTotal - usedOtherCost

    val usedReveal: Set<Int> get() = used.mapNotNull { it.revealIndex.takeIf { i -> i >= 0 } }.toSet()

    fun typeCount(type: String): Int = used.count { it.card.type == type }

    fun summary(): String =
        "残り $remaining/$MAX_COST ・ 使用 ${used.size}枚\n" +
            "攻 ${typeCount("攻撃")} / 防 ${typeCount("防御")} / 速 ${typeCount("スピード")} / バ ${typeCount("バランス")}\n" +
            "公開3枚以外の残り予算 $unseenBudget"

    fun toJson(): JSONObject = JSONObject()
        .put("deckName", deckName)
        .put("ownCards", JSONArray(ownCards))
        .put("ownUsed", JSONArray(ownUsed.toList()))
        .put("reveal", JSONArray(reveal.map { it.toJson() }))
        .put("used", JSONArray(used.map { it.toJson() }))
        .put("active", active)

    companion object {
        const val MAX_COST = 155

        fun fromJson(o: JSONObject): BattleState {
            val own = o.optJSONArray("ownCards") ?: JSONArray()
            val ownUsed = o.optJSONArray("ownUsed") ?: JSONArray()
            val reveal = o.optJSONArray("reveal") ?: JSONArray()
            val used = o.optJSONArray("used") ?: JSONArray()
            return BattleState(
                deckName = o.optString("deckName"),
                ownCards = (0 until own.length()).map { own.optString(it) },
                ownUsed = (0 until ownUsed.length()).map { ownUsed.optInt(it) }.toSet(),
                reveal = (0 until reveal.length()).map { BattleCard.fromJson(reveal.getJSONObject(it)) },
                used = (0 until used.length()).map { UsedEntry.fromJson(used.getJSONObject(it)) },
                active = o.optBoolean("active"),
            )
        }
    }
}

/**
 * 本体とフローティング小窓で共有する保存層。
 * どちらで入力しても同じ状態を読み書きするので、小窓だけで対戦を回せる。
 */
object BattleStore {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("bunshin", Context.MODE_PRIVATE)

    fun readDecks(ctx: Context): List<Deck> = try {
        val arr = JSONArray(prefs(ctx).getString("decks", "[]"))
        (0 until arr.length()).map { i ->
            val obj = arr.getJSONObject(i)
            val cards = obj.getJSONArray("cards")
            Deck(obj.getString("name"), (0 until cards.length()).map { cards.getString(it) })
        }
    } catch (_: Exception) {
        emptyList()
    }

    fun saveDecks(ctx: Context, decks: List<Deck>) {
        val arr = JSONArray()
        decks.forEach { deck ->
            arr.put(JSONObject().put("name", deck.name).put("cards", JSONArray(deck.cards)))
        }
        prefs(ctx).edit().putString("decks", arr.toString()).apply()
    }

    fun readBattle(ctx: Context): BattleState = try {
        val raw = prefs(ctx).getString("battle", null) ?: return BattleState()
        BattleState.fromJson(JSONObject(raw))
    } catch (_: Exception) {
        BattleState()
    }

    fun saveBattle(ctx: Context, state: BattleState) {
        prefs(ctx).edit().putString("battle", state.toJson().toString()).apply()
    }

    /** 読み直してから変換して保存する。小窓と本体の同時操作で上書きし合わないため。 */
    fun updateBattle(ctx: Context, transform: (BattleState) -> BattleState): BattleState {
        val next = transform(readBattle(ctx))
        saveBattle(ctx, next)
        return next
    }
}
