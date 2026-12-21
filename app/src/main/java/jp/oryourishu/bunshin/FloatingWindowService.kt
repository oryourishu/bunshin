package jp.oryourishu.bunshin

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.provider.MediaStore
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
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
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions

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

    // 画面読み取り
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var screenWidth = 0
    private var screenHeight = 0
    private var status: String? = null
    private var debugRaw: String? = null
    private var lastCrop: Bitmap? = null
    private var lastCropTop = 0
    private var pendingCards: List<BattleCard> = emptyList()
    private val recognizer by lazy {
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    }

    private val gold = 0xFFFFC857.toInt()
    private val panel = 0xF51A2130.toInt()
    private val panelLight = 0xFF2E3A52.toInt()
    private val muted = 0xFFC3CCDD.toInt()

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (root == null) show()
        if (intent?.action == ACTION_START_CAPTURE) {
            val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
            @Suppress("DEPRECATION")
            val data = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
            if (data != null) startCapture(resultCode, data)
        }
        render()
        return START_NOT_STICKY
    }

    private fun show() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(panel)
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), 0xFF3A4358.toInt())
            }
            setPadding(dp(12), dp(10), dp(12), dp(12))
        }
        val lp = WindowManager.LayoutParams(
            dp(340),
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

    private fun button(
        label: String, bg: Int = panelLight, color: Int = Color.WHITE,
        heightDp: Int = 44, textSizeSp: Float = 14f, alignStart: Boolean = false,
        onClick: () -> Unit
    ): Button =
        Button(this).apply {
            text = label
            textSize = textSizeSp
            setTextColor(color)
            isAllCaps = false
            if (alignStart) gravity = Gravity.CENTER_VERTICAL or Gravity.START
            background = GradientDrawable().apply {
                setColor(bg)
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(10), dp(4), dp(10), dp(4))
            minHeight = dp(heightDp)
            minimumHeight = dp(heightDp)
            minWidth = 0
            minimumWidth = 0
            setOnClickListener { onClick() }
        }

    private fun typeBg(type: String): Int = when (type) {
        "攻撃" -> 0xFF4A2430.toInt()
        "防御" -> 0xFF1E3A4D.toInt()
        "スピード" -> 0xFF4D3F1E.toInt()
        else -> 0xFF37294D.toInt()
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
            if (expanded) "BUNSHIN" else "残り ${state.remaining} ・ 公開外 ${state.unseenBudget}",
            16f, gold, bold = true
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
                LinearLayout.LayoutParams.MATCH_PARENT,
                when {
                    inputOpen || ownOpen -> dp(520)
                    pendingCards.isNotEmpty() || debugRaw != null -> dp(440)
                    else -> LinearLayout.LayoutParams.WRAP_CONTENT
                }
            )
            addView(body)
        }
        box.addView(scroll)

        status?.let { body.addView(text(it, 15f, gold, bold = true)) }
        debugRaw?.let { body.addView(text(it, 11f, muted)) }

        if (!state.active) {
            if (state.deckName.isEmpty()) {
                body.addView(text("対戦が開始されていません。本体でデッキ選択→公開3枚登録をしてください。", 13f, muted))
                body.addView(button("アプリを開く") { openApp() })
                return
            }
            // デッキ選択済み・公開3枚待ち：公開画面を読み取って対戦開始できる
            body.addView(text("デッキ：${state.deckName}", 13f))
            body.addView(text("相手の公開3枚が出ている画面で読み取ってください", 12f, muted))
            body.addView(captureButton("画面から公開3枚を読み取る"))
            pendingPanel(state)?.let { body.addView(it) }
            body.addView(button("手入力する（アプリを開く）") { openApp() })
            return
        }

        body.addView(captureButton("画面から相手カードを読み取る"))
        pendingPanel(state)?.let { body.addView(it) }

        val metrics = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("相手の残り" to state.remaining, "公開3枚以外" to state.unseenBudget)
            .forEach { (label, value) ->
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        setColor(panelLight)
                        cornerRadius = dp(12).toFloat()
                    }
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                    ).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
                }
                cell.addView(text(label, 13f, muted))
                cell.addView(text(value.toString(), 34f, gold, bold = true))
                metrics.addView(cell)
            }
        body.addView(metrics)
        body.addView(
            text(
                "使用 ${state.used.size}枚　攻 ${state.typeCount("攻撃")} / 防 ${state.typeCount("防御")} / " +
                    "速 ${state.typeCount("スピード")} / バ ${state.typeCount("バランス")}　" +
                    "自分 残り${state.ownCards.size - state.ownUsed.size}枚",
                14f, muted
            )
        )

        // 初期公開3枚：タップで使用登録、もう一度タップで取り消し
        body.addView(text("公開カード（タップで使用）", 12f, gold, bold = true).apply {
            setPadding(0, dp(8), 0, dp(2))
        })
        state.reveal.forEachIndexed { i, card ->
            val usedAlready = i in state.usedReveal
            body.addView(
                button(
                    "公開${i + 1} ${card.label()}" + if (usedAlready) " ・ 使用済み" else "",
                    bg = if (usedAlready) 0xFF23262E.toInt() else typeBg(card.type),
                    color = if (usedAlready) muted else Color.WHITE,
                    heightDp = 50, textSizeSp = 15f, alignStart = true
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
            state.used.asReversed().take(6).forEach { entry ->
                body.addView(
                    text(
                        (if (entry.revealIndex >= 0) "公開${entry.revealIndex + 1} " else "") + entry.card.label(),
                        14f, muted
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
            state.ownCards.withIndex().chunked(2).forEach { pair ->
                body.addView(row(*pair.map { (i, name) ->
                    val usedAlready = i in state.ownUsed
                    button(
                        name + if (usedAlready) " ✓" else "",
                        bg = if (usedAlready) 0xFF23262E.toInt() else panelLight,
                        color = if (usedAlready) muted else Color.WHITE,
                        heightDp = 46, textSizeSp = 14f, alignStart = true
                    ) {
                        BattleStore.updateBattle(this) { s ->
                            s.copy(ownUsed = if (i in s.ownUsed) s.ownUsed - i else s.ownUsed + i)
                        }
                        render()
                    }
                }.toTypedArray()))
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
                color = if (target == i) Color.BLACK else Color.WHITE,
                heightDp = 56, textSizeSp = 18f) {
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
            panelView.addView(row(*nums.map { n ->
                button(n.toString(), heightDp = 54, textSizeSp = 20f) { pressDigit(n) }
            }.toTypedArray()))
        }
        panelView.addView(row(
            button("⌫", heightDp = 54, textSizeSp = 20f) { pressDelete() },
            button("0", heightDp = 54, textSizeSp = 20f) { pressDigit(0) },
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


    private fun captureButton(label: String): Button =
        button(
            if (mediaProjection == null) "$label（先に許可）" else label,
            bg = gold, color = Color.BLACK, heightDp = 58, textSizeSp = 17f
        ) {
            if (mediaProjection == null) {
                status = "画面共有を許可したら、もう一度このボタンを押してください"
                render()
                startActivity(
                    Intent(this, CapturePermissionActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } else {
                captureAndRecognize()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(4)) }
        }

    /** 読み取り結果の確認パネル。勝手に登録せず、必ず確認してから入れる。 */
    private fun pendingPanel(state: BattleState): LinearLayout? {
        if (pendingCards.isEmpty()) return null
        val panelView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        panelView.addView(text("読み取り結果", 15f, gold, bold = true))
        pendingCards.forEachIndexed { i, card ->
            val match = state.reveal.indices.firstOrNull { idx ->
                idx !in state.usedReveal && state.reveal[idx] == card
            }
            panelView.addView(
                text(
                    "${i + 1}. ${card.label()}" +
                        if (match != null) "（公開${match + 1}と一致）" else "",
                    16f
                )
            )
        }
        if (!state.active && pendingCards.size != 3) {
            panelView.addView(text("3枚読めていません。公開画面でもう一度読み取るか、手入力してください", 12f, muted))
        }
        if (state.active && state.used.lastOrNull()?.card == pendingCards.firstOrNull()) {
            panelView.addView(text("直前に登録したカードと同じです。二重登録に注意", 12f, muted))
        }
        panelView.addView(row(
            button("この内容で登録", bg = gold, color = Color.BLACK) {
                val cards = pendingCards
                BattleStore.updateBattle(this) { s ->
                    if (!s.active) {
                        s.copy(reveal = cards, used = emptyList(), ownUsed = emptySet(), active = true)
                    } else {
                        val card = cards.first()
                        val match = s.reveal.indices.firstOrNull { idx ->
                            idx !in s.usedReveal && s.reveal[idx] == card
                        }
                        s.copy(used = s.used + UsedEntry(card, match ?: -1))
                    }
                }
                pendingCards = emptyList()
                status = "登録しました"
                render()
            },
            button("やり直し") {
                pendingCards = emptyList()
                status = null
                render()
            }
        ))
        return panelView
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        val metrics = resources.displayMetrics
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels

        val channel = NotificationChannel(
            "bunshin_capture", "画面読み取り", NotificationManager.IMPORTANCE_LOW
        )
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(channel)
        val notification: Notification = Notification.Builder(this, "bunshin_capture")
            .setContentTitle("Bunshin 画面読み取り待機中")
            .setContentText("小窓のボタンで相手カードを読み取れます")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, notification)
        }

        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = manager.getMediaProjection(resultCode, data)
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                mediaProjection = null
                virtualDisplay?.release()
                virtualDisplay = null
                status = "画面共有が終了しました。読み取るには再許可が必要です"
                Handler(Looper.getMainLooper()).post { render() }
            }
        }, Handler(Looper.getMainLooper()))
        mediaProjection = projection

        val reader = ImageReader.newInstance(
            screenWidth, screenHeight, android.graphics.PixelFormat.RGBA_8888, 2
        )
        imageReader = reader
        virtualDisplay = projection.createVirtualDisplay(
            "bunshin-capture", screenWidth, screenHeight, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, null
        )
        status = "読み取り準備OK。ゲーム画面で読み取りボタンを押してください"
    }

    private fun captureAndRecognize() {
        val reader = imageReader ?: return
        // 小窓自体が写り込まないよう一瞬隠してから撮る
        root?.visibility = View.INVISIBLE
        status = "読み取り中…"
        // 小窓が写った古いフレームを捨ててから撮る
        while (true) {
            val stale = reader.acquireLatestImage() ?: break
            stale.close()
        }
        Handler(Looper.getMainLooper()).postDelayed({ grabFrame(reader, 0) }, 600)
    }

    private fun grabFrame(reader: ImageReader, attempt: Int) {
        val image = reader.acquireLatestImage()
        if (image == null) {
            if (attempt < 5) {
                Handler(Looper.getMainLooper()).postDelayed({ grabFrame(reader, attempt + 1) }, 200)
            } else {
                root?.visibility = View.VISIBLE
                status = "画面を取得できませんでした。もう一度押してください"
                render()
            }
            return
        }
        val bitmap = try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val rowPadding = plane.rowStride - plane.pixelStride * screenWidth
            val paddedWidth = screenWidth + rowPadding / plane.pixelStride
            val padded = Bitmap.createBitmap(paddedWidth, screenHeight, Bitmap.Config.ARGB_8888)
            padded.copyPixelsFromBuffer(buffer)
            Bitmap.createBitmap(padded, 0, 0, screenWidth, screenHeight)
        } finally {
            image.close()
        }
        root?.visibility = View.VISIBLE
        recognize(bitmap)
    }

    private fun recognize(bitmap: Bitmap) {
        val state = BattleStore.readBattle(this)
        // 相手カードのある範囲だけ切り取って2倍に拡大すると小さい数字が読みやすい
        val cropLeft: Int
        val cropTop: Int
        val cropWidth: Int
        val cropHeight: Int
        if (state.active) {
            cropLeft = (screenWidth * 0.46).toInt()
            cropTop = (screenHeight * 0.18).toInt()
            cropWidth = screenWidth - cropLeft
            cropHeight = (screenHeight * 0.36).toInt()
        } else {
            cropLeft = 0
            cropTop = (screenHeight * 0.38).toInt()
            cropWidth = screenWidth
            cropHeight = (screenHeight * 0.29).toInt()
        }
        val cropped = Bitmap.createBitmap(bitmap, cropLeft, cropTop, cropWidth, cropHeight)
        lastCrop = cropped
        lastCropTop = cropTop
        debugRaw = null
        saveDebugCrop(cropped)
        val scaled = Bitmap.createScaledBitmap(cropped, cropWidth * 2, cropHeight * 2, true)
        runOcr(scaled, cropLeft, cropTop, state, attempt = 0, rawSoFar = "", scale = 2)
    }

    private fun runOcr(
        image: Bitmap, cropLeft: Int, cropTop: Int,
        state: BattleState, attempt: Int, rawSoFar: String, scale: Int
    ) {
        recognizer.process(InputImage.fromBitmap(image, 0))
            .addOnSuccessListener { result ->
                // 行と要素の両方を渡す（ラベルと数字が分かれて読まれることがあるため）
                val lines = mutableListOf<OcrLine>()
                result.textBlocks.forEach { block ->
                    block.lines.forEach { line ->
                        line.boundingBox?.let { box ->
                            lines.add(
                                OcrLine(
                                    line.text,
                                    cropLeft + box.left / scale, cropTop + box.top / scale,
                                    cropLeft + box.right / scale, cropTop + box.bottom / scale
                                )
                            )
                        }
                        line.elements.forEach { element ->
                            element.boundingBox?.let { box ->
                                lines.add(
                                    OcrLine(
                                        element.text,
                                        cropLeft + box.left / scale, cropTop + box.top / scale,
                                        cropLeft + box.right / scale, cropTop + box.bottom / scale
                                    )
                                )
                            }
                        }
                    }
                }
                val cards = if (state.active) {
                    listOfNotNull(ScreenParser.parseBattle(lines, screenWidth, screenHeight))
                } else {
                    ScreenParser.parseReveal(lines, screenWidth, screenHeight)
                }
                val raw = (rawSoFar + " / " + lines.joinToString(" | ") { it.text })
                    .take(400)
                val enough = if (state.active) cards.isNotEmpty() else cards.size == 3
                if (enough) {
                    pendingCards = cards
                    status = null
                    render()
                } else if (attempt == 0) {
                    // 白黒＋コントラスト強調でもう一度
                    runOcr(enhance(image), cropLeft, cropTop, state, 1, raw, scale)
                } else if (attempt == 1) {
                    // さらに拡大して三度目（公開画面の小さい数字向け）
                    val bigger = Bitmap.createScaledBitmap(
                        enhance(image), image.width * 3 / 2, image.height * 3 / 2, true
                    )
                    runOcr(bigger, cropLeft, cropTop, state, 2, raw, scale * 3 / 2)
                } else if (!state.active) {
                    // 公開画面：カード1枚ずつ切り取って拡大OCR
                    runColumnOcr(0, mutableListOf(), raw)
                } else {
                    pendingCards = cards
                    status = "読み取れませんでした"
                    debugRaw = "切り取り画像は Pictures/Bunshin に保存済み。OCR: $raw"
                    render()
                }
            }
            .addOnFailureListener { e ->
                status = "OCRに失敗しました（${e.message}）。手入力してください"
                render()
            }
    }

    private fun enhance(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val matrix = ColorMatrix().apply {
            setSaturation(0f)
            postConcat(
                ColorMatrix(
                    floatArrayOf(
                        1.6f, 0f, 0f, 0f, -60f,
                        0f, 1.6f, 0f, 0f, -60f,
                        0f, 0f, 1.6f, 0f, -60f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }
        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) }
        Canvas(out).drawBitmap(src, 0f, 0f, paint)
        return out
    }

    /** 読み取りに使った切り取り画像を保存する（真っ黒・範囲ズレの切り分け用）。 */
    private fun saveDebugCrop(bitmap: Bitmap) {
        try {
            val name = "bunshin_" + System.currentTimeMillis() + ".png"
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Bunshin")
                }
                val uri = contentResolver.insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
                ) ?: return
                contentResolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            }
        } catch (_: Exception) {
            // 保存できなくても読み取り自体は続ける
        }
    }


    /** 公開画面用：相手3枚を1枚ずつ切り取り、3倍拡大して順にOCRする。 */
    private fun runColumnOcr(index: Int, acc: MutableList<BattleCard?>, rawSoFar: String) {
        val crop = lastCrop
        if (crop == null || index >= 3) {
            val cards = acc.filterNotNull()
            pendingCards = cards
            if (cards.size == 3) {
                status = null
                debugRaw = null
            } else {
                status = "読み取れませんでした（${cards.size}/3枚）"
                debugRaw = "切り取り画像は Pictures/Bunshin に保存済み。OCR: " + rawSoFar.take(500)
            }
            render()
            return
        }
        // カード列の範囲（画面幅比）と、crop内での縦範囲
        val xRanges = listOf(0.09 to 0.375, 0.375 to 0.635, 0.635 to 0.905)
        val (x0, x1) = xRanges[index]
        val left = (screenWidth * x0).toInt()
        val width = (screenWidth * (x1 - x0)).toInt()
        val topInCrop = ((screenHeight * 0.455).toInt() - lastCropTop).coerceAtLeast(0)
        val heightInCrop = ((screenHeight * 0.20).toInt())
            .coerceAtMost(crop.height - topInCrop)
        val column = Bitmap.createBitmap(crop, left, topInCrop, width, heightInCrop)
        val scaled = Bitmap.createScaledBitmap(column, width * 3, heightInCrop * 3, true)
        val columnTop = lastCropTop + topInCrop
        recognizer.process(InputImage.fromBitmap(enhance(scaled), 0))
            .addOnSuccessListener { result ->
                val lines = mutableListOf<OcrLine>()
                result.textBlocks.forEach { block ->
                    block.lines.forEach { line ->
                        line.boundingBox?.let { box ->
                            lines.add(
                                OcrLine(
                                    line.text,
                                    left + box.left / 3, columnTop + box.top / 3,
                                    left + box.right / 3, columnTop + box.bottom / 3
                                )
                            )
                        }
                        line.elements.forEach { element ->
                            element.boundingBox?.let { box ->
                                lines.add(
                                    OcrLine(
                                        element.text,
                                        left + box.left / 3, columnTop + box.top / 3,
                                        left + box.right / 3, columnTop + box.bottom / 3
                                    )
                                )
                            }
                        }
                    }
                }
                acc.add(ScreenParser.parseSingleCard(lines, screenWidth, screenHeight))
                val raw = rawSoFar + " / 列${index + 1}: " +
                    lines.joinToString(" | ") { it.text }
                runColumnOcr(index + 1, acc, raw)
            }
            .addOnFailureListener {
                acc.add(null)
                runColumnOcr(index + 1, acc, rawSoFar)
            }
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
        virtualDisplay?.release()
        imageReader?.close()
        mediaProjection?.stop()
        recognizer.close()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START_CAPTURE = "jp.oryourishu.bunshin.START_CAPTURE"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
