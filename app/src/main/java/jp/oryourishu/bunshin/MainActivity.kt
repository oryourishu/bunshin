package jp.oryourishu.bunshin

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

// タイプ色はゲーム側のカード色に寄せる：攻撃=赤 / 防御=青 / スピード=黄 / バランス=紫
private val bg = Color(0xFF0E1116)
private val panel = Color(0xFF1A2130)
private val panelLight = Color(0xFF2A3448)
private val gold = Color(0xFFFFC857)
private val muted = Color(0xFFC3CCDD)
private val atkColor = Color(0xFFFF6B81)
private val defColor = Color(0xFF4CC3FF)
private val spdColor = Color(0xFFFFC857)
private val balColor = Color(0xFFB388FF)

private fun typeColor(type: String): Color = when (type) {
    "攻撃" -> atkColor
    "防御" -> defColor
    "スピード" -> spdColor
    else -> balColor
}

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

    var deckName by remember { mutableStateOf("") }
    var names by remember { mutableStateOf(List(12) { "" }) }
    var editingIndex by remember { mutableStateOf(-1) }
    var bulkText by remember { mutableStateOf("") }
    var bulkOpen by remember { mutableStateOf(false) }

    var chosen by remember { mutableStateOf<Deck?>(null) }
    var revealDraft by remember { mutableStateOf(listOf<BattleCard>()) }
    var step by remember { mutableIntStateOf(0) }

    var atk by remember { mutableIntStateOf(0) }
    var def by remember { mutableIntStateOf(0) }
    var spd by remember { mutableIntStateOf(0) }
    var growth by remember { mutableIntStateOf(3) }
    var target by remember { mutableIntStateOf(0) }
    var addDialog by remember { mutableStateOf(false) }
    var battleTab by remember { mutableIntStateOf(0) } // 0=相手の使用済み 1=自分のデッキ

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

    fun chooseDeck(deck: Deck) {
        chosen = deck
        updateBattle { BattleState(deckName = deck.name, ownCards = deck.cards) }
        revealDraft = emptyList()
        step = 0
        resetInput()
        page = "reveal"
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
            primary = gold, onPrimary = Color.Black, background = bg, surface = panel,
            onSurface = Color.White, onBackground = Color.White
        )
    ) {
        Surface(Modifier.fillMaxSize(), color = bg) {
            Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp)) {
                when (page) {
                    "home" -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("BUNSHIN", color = gold, fontWeight = FontWeight.Black, fontSize = 26.sp)
                            Spacer(Modifier.weight(1f))
                            Text("コスト管理ツール", color = muted, fontSize = 14.sp)
                        }
                        Spacer(Modifier.height(16.dp))
                        if (battle.active) {
                            Column(
                                Modifier.fillMaxWidth()
                                    .background(Color(0xFF2A2113), RoundedCornerShape(16.dp))
                                    .border(1.dp, gold, RoundedCornerShape(16.dp))
                                    .clickable { page = "battle" }
                                    .padding(16.dp)
                            ) {
                                Text("対戦中：${battle.deckName}", fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                Text(
                                    "相手の残り ${battle.remaining} ・ 公開3枚以外 ${battle.unseenBudget} ・ 使用 ${battle.used.size}枚",
                                    color = muted, fontSize = 15.sp
                                )
                                Text("タップで対戦画面へ", color = gold, fontSize = 14.sp)
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                        Button(
                            onClick = { page = "choose" },
                            modifier = Modifier.fillMaxWidth().height(72.dp),
                            shape = RoundedCornerShape(16.dp)
                        ) { Text("対戦開始", fontSize = 22.sp, fontWeight = FontWeight.Bold) }
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = {
                                deckName = ""; names = List(12) { "" }; editingIndex = -1
                                bulkText = ""; bulkOpen = false; page = "register"
                            },
                            modifier = Modifier.fillMaxWidth().height(58.dp),
                            shape = RoundedCornerShape(16.dp)
                        ) { Text("デッキ登録", fontSize = 18.sp) }
                        Spacer(Modifier.height(20.dp))
                        Text("登録デッキ（${decks.size}）　タップでそのまま対戦開始", color = muted, fontSize = 14.sp)
                        Spacer(Modifier.height(6.dp))
                        if (decks.isEmpty()) {
                            Text("まだデッキがありません。まずデッキ登録から12枚入れてください。", color = muted)
                        }
                        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(decks) { deck ->
                                Column(
                                    Modifier.fillMaxWidth()
                                        .background(panel, RoundedCornerShape(14.dp))
                                        .clickable { chooseDeck(deck) }
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            deck.name, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                        TextButton(onClick = {
                                            deckName = deck.name
                                            names = deck.cards + List(12 - deck.cards.size) { "" }
                                            editingIndex = decks.indexOf(deck)
                                            bulkOpen = false
                                            page = "register"
                                        }) { Text("編集") }
                                        TextButton(onClick = {
                                            decks = decks - deck
                                            BattleStore.saveDecks(ctx, decks)
                                        }) { Text("削除", color = muted) }
                                    }
                                    Text(
                                        deck.cards.joinToString(" / "), color = muted, fontSize = 14.sp, lineHeight = 19.sp,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis
                                    )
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
                        Spacer(Modifier.height(6.dp))
                        TextButton(onClick = { bulkOpen = !bulkOpen }) {
                            Text(if (bulkOpen) "まとめて貼り付けを閉じる" else "カード名をまとめて貼り付ける")
                        }
                        if (bulkOpen) {
                            OutlinedTextField(
                                bulkText, { bulkText = it },
                                label = { Text("1行に1枚（最大12枚）") },
                                modifier = Modifier.fillMaxWidth().height(120.dp)
                            )
                            Button(
                                onClick = {
                                    val lines = bulkText.lines().map { it.trim() }
                                        .filter { it.isNotEmpty() }.take(12)
                                    names = lines + List(12 - lines.size) { "" }
                                    bulkOpen = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("12枚の欄に反映") }
                            Spacer(Modifier.height(6.dp))
                        }
                        Text("入力済み ${names.count { it.isNotBlank() }} / 12", color = muted, fontSize = 12.sp)
                        LazyColumn(
                            Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(names.size) { i ->
                                OutlinedTextField(
                                    names[i],
                                    { v -> names = names.toMutableList().also { it[i] = v } },
                                    label = { Text("${i + 1}枚目") }, singleLine = true,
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
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("保存", fontSize = 17.sp, fontWeight = FontWeight.Bold) }
                    }

                    "choose" -> {
                        Top("デッキ選択") { page = "home" }
                        if (decks.isEmpty()) {
                            Text("先にデッキを登録してください", color = muted)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { page = "register" }) { Text("デッキ登録") }
                        }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(decks) { deck ->
                                Column(
                                    Modifier.fillMaxWidth()
                                        .background(panel, RoundedCornerShape(14.dp))
                                        .clickable { chooseDeck(deck) }
                                        .padding(16.dp)
                                ) {
                                    Text(deck.name, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                    Text(
                                        deck.cards.joinToString(" / "), color = muted, fontSize = 14.sp, lineHeight = 19.sp,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    "reveal" -> {
                        Top("相手の公開カード") { page = "choose" }
                        Text("デッキ：${chosen?.name ?: battle.deckName}", color = muted, fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { startCaptureFlow() },
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("画面から公開3枚を読み取る", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
                        Text(
                            "対戦前に押して画面共有を許可 → ゲームの公開画面で小窓のボタンを押すだけ",
                            color = muted, fontSize = 12.sp
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("手入力", fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(10.dp))
                            (0..2).forEach { i ->
                                val done = i < revealDraft.size
                                Box(
                                    Modifier.size(28.dp)
                                        .background(
                                            if (done) gold else panelLight,
                                            RoundedCornerShape(14.dp)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        if (done) "✓" else "${i + 1}",
                                        color = if (done) Color.Black else muted,
                                        fontWeight = FontWeight.Bold, fontSize = 13.sp
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                            }
                            Spacer(Modifier.weight(1f))
                            Text("${step + 1}枚目 / 3", color = gold, fontWeight = FontWeight.Bold)
                        }
                        revealDraft.forEachIndexed { i, c ->
                            Text("公開${i + 1}　${c.label()}", color = typeColor(c.type), fontSize = 13.sp)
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
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                val newDraft = revealDraft + BattleCard(atk, def, spd, growth)
                                revealDraft = newDraft
                                resetInput()
                                if (step == 2) {
                                    val deck = chosen
                                    updateBattle {
                                        BattleState(
                                            deckName = deck?.name ?: battle.deckName,
                                            ownCards = deck?.cards ?: battle.ownCards,
                                            reveal = newDraft,
                                            active = true
                                        )
                                    }
                                    page = "battle"
                                    if (Settings.canDrawOverlays(ctx)) startOverlay()
                                } else {
                                    step++
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(
                                if (step == 2) "対戦開始" else "次のカードへ",
                                fontSize = 17.sp, fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    "battle" -> {
                        Top("対戦中") { page = "home" }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BigMetric("相手の残りコスト", battle.remaining, gold, Modifier.weight(1f))
                            BigMetric("公開3枚以外の予算", battle.unseenBudget, Color.White, Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TypeChip("攻撃", battle.typeCount("攻撃"), Modifier.weight(1f))
                            TypeChip("防御", battle.typeCount("防御"), Modifier.weight(1f))
                            TypeChip("スピード", battle.typeCount("スピード"), Modifier.weight(1f))
                            TypeChip("バランス", battle.typeCount("バランス"), Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(10.dp))
                        Text("公開カード（タップで使用／再タップで取消）", color = muted, fontSize = 14.sp)
                        battle.reveal.forEachIndexed { i, c ->
                            val usedAlready = i in battle.usedReveal
                            Row(
                                Modifier.fillMaxWidth()
                                    .background(panel, RoundedCornerShape(10.dp))
                                    .clickable {
                                        updateBattle { s ->
                                            if (i in s.usedReveal) {
                                                s.copy(used = s.used.filterNot { it.revealIndex == i })
                                            } else {
                                                s.copy(used = s.used + UsedEntry(c, i))
                                            }
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier.size(width = 6.dp, height = 28.dp)
                                        .background(typeColor(c.type), RoundedCornerShape(3.dp))
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "公開${i + 1}　${c.type}　${c.atk}/${c.def}/${c.spd} +${c.growth}",
                                        color = if (usedAlready) muted else Color.White,
                                        fontWeight = FontWeight.Bold, fontSize = 17.sp
                                    )
                                }
                                Text(
                                    if (usedAlready) "使用済み" else "Cost ${c.cost}",
                                    color = if (usedAlready) muted else gold,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SegmentButton("相手の使用済み ${battle.used.size}", battleTab == 0, Modifier.weight(1f)) {
                                battleTab = 0
                            }
                            SegmentButton(
                                "自分のデッキ 残り${battle.ownCards.size - battle.ownUsed.size}",
                                battleTab == 1, Modifier.weight(1f)
                            ) { battleTab = 1 }
                        }
                        Spacer(Modifier.height(6.dp))
                        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (battleTab == 0) {
                                if (battle.used.isEmpty()) {
                                    item { Text("まだ登録がありません", color = muted) }
                                }
                                items(battle.used.asReversed()) { entry ->
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .background(panel, RoundedCornerShape(8.dp))
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            Modifier.size(width = 6.dp, height = 22.dp)
                                                .background(typeColor(entry.card.type), RoundedCornerShape(3.dp))
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            (if (entry.revealIndex >= 0) "公開${entry.revealIndex + 1} " else "") +
                                                "${entry.card.type} ${entry.card.atk}/${entry.card.def}/${entry.card.spd} +${entry.card.growth}",
                                            modifier = Modifier.weight(1f), fontSize = 16.sp
                                        )
                                        Text("Cost ${entry.card.cost}", color = gold, fontWeight = FontWeight.Bold)
                                    }
                                }
                            } else {
                                items(battle.ownCards.withIndex().chunked(2)) { pair ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        pair.forEach { (i, name) ->
                                            val usedAlready = i in battle.ownUsed
                                            Box(
                                                Modifier.weight(1f)
                                                    .background(
                                                        if (usedAlready) Color(0xFF23262E) else panelLight,
                                                        RoundedCornerShape(10.dp)
                                                    )
                                                    .clickable {
                                                        updateBattle { s ->
                                                            s.copy(
                                                                ownUsed = if (i in s.ownUsed) s.ownUsed - i else s.ownUsed + i
                                                            )
                                                        }
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 12.dp)
                                            ) {
                                                Text(
                                                    name + if (usedAlready) " ✓" else "",
                                                    color = if (usedAlready) muted else Color.White,
                                                    fontSize = 15.sp, maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { startCaptureFlow() },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("画面から相手カードを読み取る", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { resetInput(); addDialog = true },
                                modifier = Modifier.weight(1f).height(48.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) { Text("手入力") }
                            OutlinedButton(
                                onClick = { updateBattle { s -> s.copy(used = s.used.dropLast(1)) } },
                                modifier = Modifier.weight(1f).height(48.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) { Text("1手戻す") }
                            OutlinedButton(
                                onClick = { startOverlay() },
                                modifier = Modifier.weight(1f).height(48.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) { Text("小窓表示") }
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
    val values = listOf(atk, def, spd)
    val labels = listOf("攻撃" to atkColor, "守備" to defColor, "速さ" to spdColor)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            labels.forEachIndexed { i, (label, color) ->
                val selected = target == i
                Column(
                    Modifier.weight(1f)
                        .background(panel, RoundedCornerShape(14.dp))
                        .border(
                            if (selected) 2.dp else 1.dp,
                            if (selected) color else panelLight,
                            RoundedCornerShape(14.dp)
                        )
                        .clickable { onTarget(i) }
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(label, color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(
                        values[i].toString(), fontSize = 34.sp, fontWeight = FontWeight.Black,
                        color = if (selected) Color.White else muted
                    )
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("育ち", color = muted, fontSize = 13.sp)
            listOf(3, 0).forEach { n ->
                SegmentButton("+$n", growth == n, Modifier.weight(1f)) { onGrowth(n) }
            }
            if (growthExpanded) {
                listOf(1, 2).forEach { n ->
                    SegmentButton("+$n", growth == n, Modifier.weight(1f)) { onGrowth(n) }
                }
            } else {
                SegmentButton("その他", false, Modifier.weight(1f)) { growthExpanded = true }
            }
        }
        val preview = BattleCard(atk, def, spd, growth)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(width = 6.dp, height = 22.dp)
                    .background(typeColor(preview.type), RoundedCornerShape(3.dp))
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "${preview.type}カード ・ コスト ${preview.cost}",
                color = typeColor(preview.type), fontWeight = FontWeight.Bold, fontSize = 16.sp
            )
        }
        Pad(onDigit, onDelete)
    }
}

@Composable
private fun Pad(number: (Int) -> Unit, delete: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9)).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { n ->
                    PadKey(n.toString(), Modifier.weight(1f)) { number(n) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PadKey("⌫", Modifier.weight(1f)) { delete() }
            PadKey("0", Modifier.weight(1f)) { number(0) }
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun PadKey(label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(58.dp)
            .background(panelLight, RoundedCornerShape(12.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 22.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SegmentButton(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(46.dp)
            .background(if (selected) gold else panelLight, RoundedCornerShape(10.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, color = if (selected) Color.Black else Color.White,
            fontWeight = FontWeight.Bold, fontSize = 15.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun Top(title: String, back: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "‹", color = gold, fontSize = 30.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clickable { back() }.padding(end = 14.dp)
        )
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold)
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun BigMetric(label: String, value: Int, color: Color, modifier: Modifier) {
    Column(
        modifier.background(panel, RoundedCornerShape(14.dp)).padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, color = muted, fontSize = 14.sp)
        Text(value.toString(), color = color, fontSize = 42.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun TypeChip(type: String, count: Int, modifier: Modifier) {
    Column(
        modifier.background(panel, RoundedCornerShape(10.dp)).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(type, color = typeColor(type), fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(count.toString(), fontSize = 22.sp, fontWeight = FontWeight.Black)
    }
}
