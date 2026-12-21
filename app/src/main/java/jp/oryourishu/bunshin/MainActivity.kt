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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

private val bg = Color(0xFF10131B)
private val panel = Color(0xFF1C2230)
private val gold = Color(0xFFFFC857)
private val muted = Color(0xFF9BA6B8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { Bunshin(this) }
    }
}

@Composable
private fun Bunshin(ctx: Context) {
    var decks by remember { mutableStateOf(BattleStore.readDecks(ctx)) }
    var battle by remember { mutableStateOf(BattleStore.readBattle(ctx)) }
    var page by remember { mutableStateOf("home") }

    // デッキ登録フォーム
    var deckName by remember { mutableStateOf("") }
    var names by remember { mutableStateOf(List(12) { "" }) }
    var editingIndex by remember { mutableStateOf(-1) }

    // 対戦開始フロー
    var chosen by remember { mutableStateOf<Deck?>(null) }
    var revealDraft by remember { mutableStateOf(listOf<BattleCard>()) }
    var step by remember { mutableIntStateOf(0) }

    // ステータス入力（公開3枚・使用カード共通、自前テンキー）
    var atk by remember { mutableIntStateOf(0) }
    var def by remember { mutableIntStateOf(0) }
    var spd by remember { mutableIntStateOf(0) }
    var growth by remember { mutableIntStateOf(3) }
    var target by remember { mutableIntStateOf(0) }
    var addDialog by remember { mutableStateOf(false) }

    fun resetInput() {
        atk = 0; def = 0; spd = 0; growth = 3; target = 0
    }

    fun updateBattle(transform: (BattleState) -> BattleState) {
        battle = BattleStore.updateBattle(ctx, transform)
    }

    fun startOverlay() {
        if (Settings.canDrawOverlays(ctx)) {
            ctx.startService(Intent(ctx, FloatingWindowService::class.java))
        } else {
            ctx.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + ctx.packageName)
                )
            )
        }
    }

    /** 小窓を出して画面キャプチャ許可へ進む。対戦前に許可しておくと対戦中はボタン一発。 */
    fun startCaptureFlow() {
        if (Settings.canDrawOverlays(ctx)) {
            ctx.startService(Intent(ctx, FloatingWindowService::class.java))
            ctx.startActivity(Intent(ctx, CapturePermissionActivity::class.java))
        } else {
            startOverlay()
        }
    }

    // 小窓側で入力した分を、本体に戻ったときに読み直す
    val lifecycle = (ctx as ComponentActivity).lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                decks = BattleStore.readDecks(ctx)
                battle = BattleStore.readBattle(ctx)
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = gold, background = bg, surface = panel,
            onSurface = Color.White, onBackground = Color.White
        )
    ) {
        Surface(Modifier.fillMaxSize(), color = bg) {
            Column(Modifier.fillMaxSize().padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "BUNSHIN", color = gold, fontWeight = FontWeight.Black,
                        style = MaterialTheme.typography.titleLarge
                    )
                    Spacer(Modifier.weight(1f))
                    Text("CARD BATTLE TOOL", color = muted, style = MaterialTheme.typography.labelSmall)
                }
                Spacer(Modifier.height(20.dp))

                when (page) {
                    "home" -> {
                        Text("ホーム", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(18.dp))
                        Tile("対戦開始", "デッキ選択 → 相手の公開3枚登録") { page = "choose" }
                        Spacer(Modifier.height(10.dp))
                        Tile("デッキ登録", "デッキ名＋カード名12枚・いくつでも登録可") {
                            deckName = ""; names = List(12) { "" }; editingIndex = -1; page = "register"
                        }
                        if (battle.active) {
                            Spacer(Modifier.height(10.dp))
                            Tile(
                                "対戦中：${battle.deckName}",
                                "残り ${battle.remaining}/${BattleState.MAX_COST} ・ 使用 ${battle.used.size}枚（タップで戻る）"
                            ) { page = "battle" }
                        }
                        Spacer(Modifier.height(20.dp))
                        Text("登録デッキ  ${decks.size}", color = muted)
                        LazyColumn(Modifier.weight(1f)) {
                            items(decks) { deck ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                                ) {
                                    Text("・${deck.name}", color = Color.White, modifier = Modifier.weight(1f))
                                    TextButton(onClick = {
                                        deckName = deck.name
                                        names = deck.cards + List(12 - deck.cards.size) { "" }
                                        editingIndex = decks.indexOf(deck)
                                        page = "register"
                                    }) { Text("編集") }
                                    TextButton(onClick = {
                                        decks = decks - deck
                                        BattleStore.saveDecks(ctx, decks)
                                    }) { Text("削除", color = muted) }
                                }
                            }
                        }
                    }

                    "register" -> {
                        Top(if (editingIndex >= 0) "デッキ編集" else "デッキ登録") { page = "home" }
                        OutlinedTextField(
                            deckName, { deckName = it }, label = { Text("デッキ名") },
                            singleLine = true, modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(names.size) { i ->
                                OutlinedTextField(
                                    names[i],
                                    { v -> names = names.toMutableList().also { it[i] = v } },
                                    label = { Text("カード ${i + 1}") }, singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        val valid = deckName.isNotBlank() && names.all { it.isNotBlank() }
                        Button(
                            onClick = {
                                val deck = Deck(deckName.trim(), names.map { it.trim() })
                                decks = if (editingIndex in decks.indices) {
                                    decks.toMutableList().also { it[editingIndex] = deck }
                                } else {
                                    decks + deck
                                }
                                BattleStore.saveDecks(ctx, decks)
                                page = "home"
                            },
                            enabled = valid,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("保存") }
                    }

                    "choose" -> {
                        Top("デッキ選択") { page = "home" }
                        if (decks.isEmpty()) {
                            Text("先にデッキを登録してください", color = muted)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = {
                                deckName = ""; names = List(12) { "" }; editingIndex = -1; page = "register"
                            }) { Text("デッキ登録") }
                        }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(decks) { deck ->
                                Tile(deck.name, deck.cards.joinToString(" / ")) {
                                    chosen = deck
                                    updateBattle {
                                        BattleState(deckName = deck.name, ownCards = deck.cards)
                                    }
                                    revealDraft = emptyList()
                                    step = 0
                                    resetInput()
                                    page = "reveal"
                                }
                            }
                        }
                    }

                    "reveal" -> {
                        Top("相手の初期公開カード") { page = "choose" }
                        Text(
                            "カード ${step + 1} / 3　（${chosen?.name ?: ""}）",
                            color = gold, fontWeight = FontWeight.Bold
                        )
                        Text("名前ではなくステータスと育ちを入力。コストは自動計算", color = muted)
                        Button(
                            onClick = { startCaptureFlow() },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("画面から公開3枚を読み取る（小窓）") }
                        Text("対戦前に押して画面共有を許可しておくと、公開画面で小窓のボタン一発で登録できる", color = muted,
                            style = MaterialTheme.typography.bodySmall)
                        revealDraft.forEachIndexed { i, c ->
                            Text("公開${i + 1}　${c.label()}", color = muted)
                        }
                        Spacer(Modifier.height(8.dp))
                        StatInput(
                            atk, def, spd, growth, target,
                            onTarget = { target = it },
                            onGrowth = { growth = it },
                            onDigit = { n ->
                                fun append(v: Int) = (v * 10 + n).coerceAtMost(99)
                                when (target) {
                                    0 -> atk = append(atk)
                                    1 -> def = append(def)
                                    else -> spd = append(spd)
                                }
                            },
                            onDelete = {
                                when (target) {
                                    0 -> atk /= 10
                                    1 -> def /= 10
                                    else -> spd /= 10
                                }
                            }
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                val newDraft = revealDraft + BattleCard(atk, def, spd, growth)
                                revealDraft = newDraft
                                resetInput()
                                if (step == 2) {
                                    val deck = chosen
                                    updateBattle {
                                        BattleState(
                                            deckName = deck?.name ?: "",
                                            ownCards = deck?.cards ?: emptyList(),
                                            reveal = newDraft,
                                            active = true
                                        )
                                    }
                                    page = "battle"
                                    // 権限があればそのまま小窓を出してゲームへ戻れるようにする
                                    if (Settings.canDrawOverlays(ctx)) startOverlay()
                                } else {
                                    step++
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (step == 2) "対戦開始" else "次のカード") }
                    }

                    "battle" -> {
                        Top("対戦中") { page = "home" }
                        Text("自分のデッキ：${battle.deckName}（残り ${battle.ownCards.size - battle.ownUsed.size}枚）", color = muted)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Metric("相手の残りコスト", "${battle.remaining}", Modifier.weight(1f))
                            Metric("使用済み合計", "${battle.spent}", Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Metric("公開3枚の合計", "${battle.revealTotal}", Modifier.weight(1f))
                            Metric("公開3枚以外の残り予算", "${battle.unseenBudget}", Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "使用済み ${battle.used.size}枚　攻 ${battle.typeCount("攻撃")} / " +
                                "防 ${battle.typeCount("防御")} / 速 ${battle.typeCount("スピード")} / " +
                                "バ ${battle.typeCount("バランス")}",
                            color = Color.White
                        )
                        Text("公開カード（タップで使用登録／もう一度で取消）", color = gold, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(vertical = 8.dp))
                        battle.reveal.forEachIndexed { i, c ->
                            val usedAlready = i in battle.usedReveal
                            Tile(
                                "公開${i + 1} ・ ${c.type}" + if (usedAlready) " ・ 使用済み" else "",
                                "ATK ${c.atk} / DEF ${c.def} / SPD ${c.spd} / +${c.growth} ・ Cost ${c.cost}"
                            ) {
                                updateBattle { s ->
                                    if (i in s.usedReveal) {
                                        s.copy(used = s.used.filterNot { it.revealIndex == i })
                                    } else {
                                        s.copy(used = s.used + UsedEntry(c, i))
                                    }
                                }
                            }
                            Spacer(Modifier.height(5.dp))
                        }
                        LazyColumn(Modifier.weight(1f)) {
                            items(battle.used.asReversed()) { entry ->
                                Text(
                                    (if (entry.revealIndex >= 0) "公開${entry.revealIndex + 1} " else "") + entry.card.label(),
                                    color = muted, modifier = Modifier.padding(vertical = 4.dp)
                                )
                            }
                            item {
                                Spacer(Modifier.height(10.dp))
                                Text("自分のデッキ（タップで使用済み）", color = gold, fontWeight = FontWeight.Bold)
                            }
                            items(battle.ownCards.indices.toList()) { i ->
                                val usedAlready = i in battle.ownUsed
                                Text(
                                    battle.ownCards[i] + if (usedAlready) " ・ 使用済み" else "",
                                    color = if (usedAlready) muted else Color.White,
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable {
                                            updateBattle { s ->
                                                s.copy(ownUsed = if (i in s.ownUsed) s.ownUsed - i else s.ownUsed + i)
                                            }
                                        }
                                        .padding(vertical = 8.dp)
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { resetInput(); addDialog = true },
                                modifier = Modifier.weight(1f)
                            ) { Text("使用カード入力") }
                            OutlinedButton(
                                onClick = { updateBattle { s -> s.copy(used = s.used.dropLast(1)) } },
                                modifier = Modifier.weight(1f)
                            ) { Text("1手戻す") }
                        }
                        OutlinedButton(onClick = { startCaptureFlow() }, modifier = Modifier.fillMaxWidth()) {
                            Text("画面読み取りを準備する（小窓＋画面共有許可）")
                        }
                        OutlinedButton(onClick = { startOverlay() }, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                if (Settings.canDrawOverlays(ctx)) "フローティング小窓を表示"
                                else "フローティング小窓の権限を許可する"
                            )
                        }
                        TextButton(
                            onClick = {
                                updateBattle { BattleState() }
                                page = "home"
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("対戦を終了する", color = muted) }
                    }
                }
            }
        }
    }

    if (addDialog) {
        AlertDialog(
            onDismissRequest = { addDialog = false },
            title = { Text("相手の使用カードを登録") },
            text = {
                StatInput(
                    atk, def, spd, growth, target,
                    onTarget = { target = it },
                    onGrowth = { growth = it },
                    onDigit = { n ->
                        fun append(v: Int) = (v * 10 + n).coerceAtMost(99)
                        when (target) {
                            0 -> atk = append(atk)
                            1 -> def = append(def)
                            else -> spd = append(spd)
                        }
                    },
                    onDelete = {
                        when (target) {
                            0 -> atk /= 10
                            1 -> def /= 10
                            else -> spd /= 10
                        }
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val card = BattleCard(atk, def, spd, growth)
                    updateBattle { s -> s.copy(used = s.used + UsedEntry(card)) }
                    resetInput()
                    addDialog = false
                }) { Text("追加") }
            },
            dismissButton = {
                TextButton(onClick = { addDialog = false }) { Text("閉じる") }
            }
        )
    }
}

/** ステータス入力＋育ち選択＋自前テンキー。端末キーボードは開かない。 */
@Composable
private fun StatInput(
    atk: Int, def: Int, spd: Int, growth: Int, target: Int,
    onTarget: (Int) -> Unit,
    onGrowth: (Int) -> Unit,
    onDigit: (Int) -> Unit,
    onDelete: () -> Unit,
) {
    var growthExpanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        StatRow("攻撃", atk, target == 0) { onTarget(0) }
        StatRow("防御", def, target == 1) { onTarget(1) }
        StatRow("スピード", spd, target == 2) { onTarget(2) }
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("育ち", color = muted)
            // 基本は +3 / +0。+1 / +2 は展開したときだけ出す
            FilterChip(selected = growth == 3, onClick = { onGrowth(3) }, label = { Text("+3") })
            FilterChip(selected = growth == 0, onClick = { onGrowth(0) }, label = { Text("+0") })
            if (growthExpanded) {
                FilterChip(selected = growth == 1, onClick = { onGrowth(1) }, label = { Text("+1") })
                FilterChip(selected = growth == 2, onClick = { onGrowth(2) }, label = { Text("+2") })
            } else {
                TextButton(onClick = { growthExpanded = true }) { Text("その他") }
            }
        }
        val preview = BattleCard(atk, def, spd, growth)
        Text("→ ${preview.type}カード ・ コスト ${preview.cost}", color = gold, fontWeight = FontWeight.Bold)
        Pad(onDigit, onDelete)
    }
}

@Composable
private fun Top(title: String, back: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "‹", color = gold, style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.clickable { back() }.padding(end = 12.dp)
        )
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun Tile(title: String, sub: String, action: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(panel, RoundedCornerShape(14.dp))
            .clickable { action() }.padding(15.dp)
    ) {
        Text(title, color = Color.White, fontWeight = FontWeight.Bold)
        Text(sub, color = muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Metric(label: String, value: String, modifier: Modifier) {
    Column(modifier.background(panel, RoundedCornerShape(12.dp)).padding(12.dp)) {
        Text(label, color = muted, style = MaterialTheme.typography.labelSmall)
        Text(value, color = gold, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun StatRow(label: String, value: Int, selected: Boolean, choose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) Color(0xFF2A3348) else panel, RoundedCornerShape(8.dp))
            .clickable { choose() }.padding(12.dp)
    ) {
        Text(label, color = Color.White, modifier = Modifier.weight(1f))
        Text(value.toString(), color = gold, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Pad(number: (Int) -> Unit, delete: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9)).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { n ->
                    OutlinedButton(onClick = { number(n) }, modifier = Modifier.weight(1f)) {
                        Text(n.toString())
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(onClick = delete, modifier = Modifier.weight(1f)) { Text("⌫") }
            OutlinedButton(onClick = { number(0) }, modifier = Modifier.weight(1f)) { Text("0") }
            Spacer(Modifier.weight(1f))
        }
    }
}
