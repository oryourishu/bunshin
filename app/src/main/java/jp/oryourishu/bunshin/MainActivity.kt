package jp.oryourishu.bunshin

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

private val bg = Color(0xFF10131B)
private val panel = Color(0xFF1C2230)
private val gold = Color(0xFFFFC857)
private val muted = Color(0xFF9BA6B8)

data class Deck(val name: String, val cards: List<String>)
data class BattleCard(val atk: Int, val def: Int, val spd: Int, val growth: Int) {
    val cost: Int get() = atk + def + spd - growth
    val type: String get() {
        val m = maxOf(atk, def, spd)
        return if (listOf(atk, def, spd).count { it == m } > 1) "バランス"
        else if (m == atk) "攻撃" else if (m == def) "防御" else "スピード"
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { Bunshin(this) }
    }
}

@Composable
private fun Bunshin(ctx: Context) {
    val prefs = remember { ctx.getSharedPreferences("bunshin", Context.MODE_PRIVATE) }
    var decks by remember { mutableStateOf(readDecks(prefs)) }
    var page by remember { mutableStateOf("home") }
    var deckName by remember { mutableStateOf("") }
    var names by remember { mutableStateOf(List(12) { "" }) }
    var chosen by remember { mutableStateOf<Deck?>(null) }
    var reveal by remember { mutableStateOf(List(3) { BattleCard(0, 0, 0, 3) }) }
    var used by remember { mutableStateOf(listOf<BattleCard>()) }
    var usedOther by remember { mutableStateOf(listOf<BattleCard>()) }
    var usedReveal by remember { mutableStateOf(setOf<Int>()) }
    var a by remember { mutableIntStateOf(0) }
    var d by remember { mutableIntStateOf(0) }
    var s by remember { mutableIntStateOf(0) }
    var g by remember { mutableIntStateOf(3) }
    var growth by remember { mutableIntStateOf(3) }
    var step by remember { mutableIntStateOf(0) }
    var target by remember { mutableStateOf("a") }
    var addDialog by remember { mutableStateOf(false) }

    fun save() {
        val arr = JSONArray()
        decks.forEach { item ->
            arr.put(JSONObject().put("name", item.name).put("cards", JSONArray(item.cards)))
        }
        prefs.edit().putString("decks", arr.toString()).apply()
    }

    val spent = used.sumOf { it.cost }
    val revealTotal = reveal.sumOf { it.cost }
    MaterialTheme(colorScheme = darkColorScheme(primary = gold, background = bg, surface = panel, onSurface = Color.White, onBackground = Color.White)) {
        Surface(Modifier.fillMaxSize(), color = bg) {
            Column(Modifier.fillMaxSize().padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("BUNSHIN", color = gold, fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.weight(1f))
                    Text("CARD BATTLE TOOL", color = muted, style = MaterialTheme.typography.labelSmall)
                }
                Spacer(Modifier.height(20.dp))
                when (page) {
                    "home" -> {
                        Text("ホーム", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(18.dp))
                        Tile("対戦開始", "デッキ選択から対戦を開始") { page = "choose" }
                        Spacer(Modifier.height(10.dp))
                        Tile("デッキ登録", "カード12枚・デッキ数は無制限") {
                            deckName = ""; names = List(12) { "" }; page = "register"
                        }
                        Spacer(Modifier.height(20.dp))
                        Text("登録デッキ  " + decks.size, color = muted)
                        decks.forEach { Text("・" + it.name, color = Color.White, modifier = Modifier.padding(top = 6.dp)) }
                    }
                    "register" -> {
                        Top("デッキ登録") { page = "home" }
                        OutlinedTextField(deckName, { deckName = it }, label = { Text("デッキ名") }, modifier = Modifier.fillMaxWidth())
                        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(names.size) { i ->
                                OutlinedTextField(names[i], { v -> names = names.toMutableList().also { it[i] = v } },
                                    label = { Text("カード " + (i + 1)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            }
                        }
                        Button(onClick = {
                            if (deckName.isNotBlank() && names.all { it.isNotBlank() }) {
                                decks = decks + Deck(deckName.trim(), names.map { it.trim() }); save(); page = "home"
                            }
                        }, enabled = deckName.isNotBlank() && names.all { it.isNotBlank() }, modifier = Modifier.fillMaxWidth()) { Text("保存") }
                    }
                    "choose" -> {
                        Top("デッキ選択") { page = "home" }
                        if (decks.isEmpty()) {
                            Text("先にデッキを登録してください", color = muted)
                            Button(onClick = { page = "register" }) { Text("デッキ登録") }
                        }
                        decks.forEach { deck ->
                            Tile(deck.name, "12枚登録済み") {
                                chosen = deck; reveal = List(3) { BattleCard(0, 0, 0, 3) }
                                used = emptyList(); usedOther = emptyList(); usedReveal = emptySet(); step = 0; page = "reveal"
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                    "reveal" -> {
                        Top("相手の初期公開カード") { page = "choose" }
                        Text("カード " + (step + 1) + " / 3", color = gold, fontWeight = FontWeight.Bold)
                        Text("ステータスと育ちを入力", color = muted)
                        StatRow("攻撃", a) { target = "a" }
                        StatRow("防御", d) { target = "d" }
                        StatRow("スピード", s) { target = "s" }
                        Growth(g) { g = it }
                        Text("コスト " + (a + d + s - g), color = gold, fontWeight = FontWeight.Bold)
                        Pad({ n ->
                            when (target) {
                                "a" -> a = (a.toString() + n).toIntOrNull() ?: a
                                "d" -> d = (d.toString() + n).toIntOrNull() ?: d
                                else -> s = (s.toString() + n).toIntOrNull() ?: s
                            }
                        }, {
                            when (target) { "a" -> a /= 10; "d" -> d /= 10; else -> s /= 10 }
                        })
                        Button(onClick = {
                            reveal = reveal.toMutableList().also { it[step] = BattleCard(a, d, s, g) }
                            if (step == 2) page = "battle" else step++
                            a = 0; d = 0; s = 0; g = 3
                        }, modifier = Modifier.fillMaxWidth()) { Text(if (step == 2) "対戦開始" else "次のカード") }
                    }
                    "battle" -> {
                        Top("対戦中") { page = "home" }
                        Text("自分のデッキ：" + (chosen?.name ?: "-"), color = muted)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Metric("残りコスト", (155 - spent).toString(), Modifier.weight(1f))
                            Metric("使用済み", spent.toString(), Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Metric("初期公開3枚の合計", revealTotal.toString(), Modifier.weight(1f))
                            Metric("公開3枚以外の残り予算", (155 - revealTotal - usedOther.sumOf { it.cost }).toString(), Modifier.weight(1f))
                        }
                        Text("公開カード（タップで使用登録）", color = gold, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp))
                        reveal.forEachIndexed { i, c ->
                            Tile("公開 " + (i + 1) + " ・ " + c.type + if (usedReveal.contains(i)) " ・ 使用済み" else "",
                                "ATK " + c.atk + " / DEF " + c.def + " / SPD " + c.spd + " / +" + c.growth + " ・ Cost " + c.cost) {
                                if (!usedReveal.contains(i)) { used = used + c; usedReveal = usedReveal + i }
                            }
                            Spacer(Modifier.height(5.dp))
                        }
                        Text("使用済み " + used.size + "枚   攻 " + used.count { it.type == "攻撃" } +
                            " / 防 " + used.count { it.type == "防御" } + " / 速 " + used.count { it.type == "スピード" } +
                            " / バ " + used.count { it.type == "バランス" }, color = Color.White)
                        LazyColumn(Modifier.weight(1f)) {
                            items(used) { c -> Text(c.type + "  Cost " + c.cost + "  (" + c.atk + "/" + c.def + "/" + c.spd + ")",
                                color = muted, modifier = Modifier.padding(vertical = 4.dp)) }
                        }
                        Button(onClick = { addDialog = true }, modifier = Modifier.fillMaxWidth()) { Text("新しい使用カードを入力") }
                        OutlinedButton(onClick = {
                            if (Settings.canDrawOverlays(ctx)) {
                                ctx.startService(Intent(ctx, FloatingWindowService::class.java)
                                    .putExtra("summary", "残り " + (155 - spent) + "/155 ・ 使用 " + used.size + "枚\n攻 " + used.count { it.type == "攻撃" } + " / 防 " + used.count { it.type == "防御" } + " / 速 " + used.count { it.type == "スピード" } + " / バ " + used.count { it.type == "バランス" } + "\n公開3枚以外の残り予算 " + (155 - revealTotal - usedOther.sumOf { it.cost })))
                            } else {
                                ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)))
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Text("フローティング小窓を表示") }
                    }
                }
            }
        }
    }
    if (addDialog) {
        AlertDialog(onDismissRequest = { addDialog = false }, title = { Text("使用カードを登録") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatRow("攻撃", a) { target = "a" }; StatRow("防御", d) { target = "d" }; StatRow("スピード", s) { target = "s" }
                    Growth(g) { g = it }
                    Text("コスト " + (a + d + s - g), color = gold)
                    Pad({ n -> when (target) {
                        "a" -> a = (a.toString() + n).toIntOrNull() ?: a
                        "d" -> d = (d.toString() + n).toIntOrNull() ?: d
                        else -> s = (s.toString() + n).toIntOrNull() ?: s
                    } }, { when (target) { "a" -> a /= 10; "d" -> d /= 10; else -> s /= 10 } })
                }
            },
            confirmButton = { TextButton(onClick = { used = used + BattleCard(a, d, s, g); usedOther = usedOther + BattleCard(a, d, s, g); a = 0; d = 0; s = 0; g = 3; addDialog = false }) { Text("追加") } },
            dismissButton = { TextButton(onClick = { addDialog = false }) { Text("閉じる") } })
    }
}

@Composable private fun Top(title: String, back: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("‹", color = gold, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.clickable { back() }.padding(end = 12.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    }
    Spacer(Modifier.height(12.dp))
}
@Composable private fun Tile(title: String, sub: String, action: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(panel, RoundedCornerShape(14.dp)).clickable { action() }.padding(15.dp)) {
        Text(title, color = Color.White, fontWeight = FontWeight.Bold)
        Text(sub, color = muted, style = MaterialTheme.typography.bodySmall)
    }
}
@Composable private fun Metric(label: String, value: String, modifier: Modifier) {
    Column(modifier.background(panel, RoundedCornerShape(12.dp)).padding(12.dp)) {
        Text(label, color = muted, style = MaterialTheme.typography.labelSmall)
        Text(value, color = gold, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    }
}
@Composable private fun StatRow(label: String, value: Int, choose: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(panel, RoundedCornerShape(8.dp)).clickable { choose() }.padding(12.dp)) {
        Text(label, color = Color.White, modifier = Modifier.weight(1f))
        Text(value.toString(), color = gold, fontWeight = FontWeight.Bold)
    }
}
@Composable private fun Growth(value: Int, change: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("育ち", color = muted)
        listOf(3, 0, 1, 2).forEach { n ->
            FilterChip(selected = value == n, onClick = { change(n) }, label = { Text("+" + n) })
        }
    }
}
@Composable private fun Pad(number: (Int) -> Unit, delete: () -> Unit) {
    Column {
        listOf(listOf(1,2,3), listOf(4,5,6), listOf(7,8,9)).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { n -> OutlinedButton(onClick = { number(n) }, modifier = Modifier.weight(1f)) { Text(n.toString()) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(onClick = delete, modifier = Modifier.weight(1f)) { Text("⌫") }
            OutlinedButton(onClick = { number(0) }, modifier = Modifier.weight(1f)) { Text("0") }
        }
    }
}
private fun readDecks(prefs: android.content.SharedPreferences): List<Deck> = try {
    val arr = JSONArray(prefs.getString("decks", "[]"))
    (0 until arr.length()).map { i ->
        val obj = arr.getJSONObject(i); val cards = obj.getJSONArray("cards")
        Deck(obj.getString("name"), (0 until cards.length()).map { cards.getString(it) })
    }
} catch (_: Exception) { emptyList() }
