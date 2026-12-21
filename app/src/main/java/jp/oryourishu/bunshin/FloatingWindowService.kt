package jp.oryourishu.bunshin

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 他のアプリの上に浮く小窓。表示だけでなく入力もここで完結する。
 * 端末キーボードは開かず、自前テンキーでステータスを入れる
 * （フローティング中に端末キーボードを開くと相手アプリ側の表示が崩れるため）。
 */
class FloatingWindowService : Service() {
    private var windowManager: WindowManager? = null
    private var root: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null

    private var expanded = true
    private var inputOpen = false
    private var ownOpen = false
    private var growthExpanded = false

    // 入力中カード
    private var atk = 0
    private var def = 0
    private var spd = 0
    private var growth = 3
    private var target = 0 // 0=攻撃 1=防御 2=スピード

    private val gold = 0xFFFFC857.toInt()
    private val panel = 0xF21C2230.toInt()
    private val panelLight = 0xFF2A3348.toInt()
    private val muted = 0xFF9BA6B8.toInt()

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (root == null) show()
        render()
        return START_NOT_STICKY
    }

    private fun show() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(panel)
                cornerRadius = dp(14).toFloat()
            }
            setPadding(dp(10), dp(8), dp(10), dp(10))
        }
        val lp = WindowManager.LayoutParams(
            dp(300),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // フォーカスを奪わないので、ゲーム側の操作・キーボードに干渉しない
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(8)
            y = dp(80)
        }
        windowManager?.addView(box, lp)
        root = box
        params = lp
    }

    private fun text(s: String, size: Float = 13f, color: Int = Color.WHITE, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun button(label: String, bg: Int = panelLight, color: Int = Color.WHITE, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 12f
            setTextColor(color)
            isAllCaps = false
            background = GradientDrawable().apply {
                setColor(bg)
                cornerRadius = dp(8).toFloat()
            }
            setPadding(dp(6), dp(4), dp(6), dp(4))
            minHeight = dp(36)
            minimumHeight = dp(36)
            setOnClickListener { onClick() }
        }

    private fun row(vararg views: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach { v ->
            addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(2), dp(2), dp(2), dp(2))
            })
        }
    }

    private fun render() {
        val box = root ?: return
        val state = BattleStore.readBattle(this)
        box.removeAllViews()

        // ヘッダー（ここを掴んでドラッグ移動）
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val title = text(
            if (expanded) "BUNSHIN" else "残り ${state.remaining} ・ 使用 ${state.used.size}枚",
            14f, gold, bold = true
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(2), dp(4), dp(2), dp(4))
        }
        header.addView(title)
        header.addView(button(if (expanded) "最小化" else "展開") {
            expanded = !expanded
            render()
        })
        header.addView(button("✕") { stopSelf() })
        attachDrag(header)
        box.addView(header)

        if (!expanded) return

        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(460)
            )
            addView(body)
        }
        box.addView(scroll)

        if (!state.active) {
            body.addView(text("対戦が開始されていません。本体でデッキ選択→公開3枚登録をしてください。", 13f, muted))
            body.addView(button("アプリを開く") { openApp() })
            return
        }

        body.addView(text(state.summary(), 13f))
        body.addView(text("自分のデッキ：${state.deckName}（残り ${state.ownCards.size - state.ownUsed.size}枚）", 12f, muted))

        // 初期公開3枚：タップで使用登録、もう一度タップで取り消し
        body.addView(text("公開カード（タップで使用）", 12f, gold, bold = true).apply {
            setPadding(0, dp(8), 0, dp(2))
        })
        state.reveal.forEachIndexed { i, card ->
            val usedAlready = i in state.usedReveal
            body.addView(
                button(
                    "公開${i + 1} ${card.label()}" + if (usedAlready) " ・ 使用済み" else "",
                    bg = if (usedAlready) 0xFF3A3F4D.toInt() else panelLight,
                    color = if (usedAlready) muted else Color.WHITE
                ) {
                    BattleStore.updateBattle(this) { s ->
                        if (i in s.usedReveal) {
                            s.copy(used = s.used.filterNot { it.revealIndex == i })
                        } else {
                            s.copy(used = s.used + UsedEntry(card, i))
                        }
                    }
                    render()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, dp(2), 0, dp(2)) }
                }
            )
        }

        // 使用済み一覧（直近を上に）
        if (state.used.isNotEmpty()) {
            body.addView(text("相手の使用済み ${state.used.size}枚", 12f, gold, bold = true).apply {
                setPadding(0, dp(8), 0, dp(2))
            })
            state.used.asReversed().forEach { entry ->
                body.addView(
                    text(
                        (if (entry.revealIndex >= 0) "公開${entry.revealIndex + 1} " else "") + entry.card.label(),
                        12f, muted
                    )
                )
            }
        }

        body.addView(row(
            button(if (inputOpen) "入力を閉じる" else "＋ 使用カード入力") {
                inputOpen = !inputOpen
                render()
            },
            button("1手戻す") {
                BattleStore.updateBattle(this) { s -> s.copy(used = s.used.dropLast(1)) }
                render()
            }
        ))

        if (inputOpen) body.addView(inputPanel())

        body.addView(row(
            button(if (ownOpen) "自分のデッキを閉じる" else "自分のデッキ") {
                ownOpen = !ownOpen
                render()
            },
            button("アプリを開く") { openApp() }
        ))

        if (ownOpen) {
            state.ownCards.forEachIndexed { i, name ->
                val usedAlready = i in state.ownUsed
                body.addView(
                    button(
                        name + if (usedAlready) " ・ 使用済み" else "",
                        bg = if (usedAlready) 0xFF3A3F4D.toInt() else panelLight,
                        color = if (usedAlready) muted else Color.WHITE
                    ) {
                        BattleStore.updateBattle(this) { s ->
                            s.copy(ownUsed = if (i in s.ownUsed) s.ownUsed - i else s.ownUsed + i)
                        }
                        render()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(0, dp(2), 0, dp(2)) }
                    }
                )
            }
        }
    }

    /** 自前テンキー付き入力パネル。端末キーボードは開かない。 */
    private fun inputPanel(): LinearLayout {
        val panelView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val values = listOf(atk, def, spd)
        val labels = listOf("攻撃", "防御", "スピード")
        panelView.addView(row(*labels.mapIndexed { i, label ->
            button("$label ${values[i]}", bg = if (target == i) gold else panelLight,
                color = if (target == i) Color.BLACK else Color.WHITE) {
                target = i
                render()
            }
        }.toTypedArray()))

        // 育ちは基本 +3 / +0。「その他」で +1 / +2 を展開
        val growthButtons = mutableListOf<View>()
        listOf(3, 0).forEach { n ->
            growthButtons.add(button("育ち +$n", bg = if (growth == n) gold else panelLight,
                color = if (growth == n) Color.BLACK else Color.WHITE) {
                growth = n
                render()
            })
        }
        if (growthExpanded) {
            listOf(1, 2).forEach { n ->
                growthButtons.add(button("+$n", bg = if (growth == n) gold else panelLight,
                    color = if (growth == n) Color.BLACK else Color.WHITE) {
                    growth = n
                    render()
                })
            }
        } else {
            growthButtons.add(button("その他") {
                growthExpanded = true
                render()
            })
        }
        panelView.addView(row(*growthButtons.toTypedArray()))

        val preview = BattleCard(atk, def, spd, growth)
        panelView.addView(text("→ ${preview.type} ・ Cost ${preview.cost}", 13f, gold, bold = true))

        listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9)).forEach { nums ->
            panelView.addView(row(*nums.map { n -> button(n.toString()) { pressDigit(n) } }.toTypedArray()))
        }
        panelView.addView(row(
            button("⌫") { pressDelete() },
            button("0") { pressDigit(0) },
            button("クリア") {
                atk = 0; def = 0; spd = 0; growth = 3; target = 0
                render()
            }
        ))
        panelView.addView(
            button("このカードを使用済みに追加", bg = gold, color = Color.BLACK) {
                val card = BattleCard(atk, def, spd, growth)
                BattleStore.updateBattle(this) { s -> s.copy(used = s.used + UsedEntry(card)) }
                atk = 0; def = 0; spd = 0; growth = 3; target = 0
                render()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(4), 0, dp(2)) }
            }
        )
        return panelView
    }

    private fun pressDigit(n: Int) {
        fun append(v: Int): Int = (v * 10 + n).coerceAtMost(99)
        when (target) {
            0 -> atk = append(atk)
            1 -> def = append(def)
            else -> spd = append(spd)
        }
        render()
    }

    private fun pressDelete() {
        when (target) {
            0 -> atk /= 10
            1 -> def /= 10
            else -> spd /= 10
        }
        render()
    }

    private fun attachDrag(handle: View) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        handle.setOnTouchListener { _, event ->
            val lp = params ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    false // ボタンのクリックは潰さない
                }
                MotionEvent.ACTION_MOVE -> {
                    // gravity が END なので x は右端からの距離
                    lp.x = startX - (event.rawX - downX).toInt()
                    lp.y = startY + (event.rawY - downY).toInt()
                    root?.let { windowManager?.updateViewLayout(it, lp) }
                    true
                }
                else -> false
            }
        }
    }

    private fun openApp() {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (launch != null) startActivity(launch)
    }

    override fun onDestroy() {
        root?.let { windowManager?.removeView(it) }
        root = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
