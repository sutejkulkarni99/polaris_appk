package com.quietpanel.app.ui

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.voice.LocationHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class SetupDialog(
    private val activity: Activity,
    private val prefs: PanelPrefs,
    private val repository: PanelRepository,
    private val location: LocationHelper,
    private val onDone: () -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private fun dp(v: Int): Int = PanelSheet.dp(activity, v)
    private fun col(id: Int): Int = ContextCompat.getColor(activity, id)

    private var posLat: Double? = prefs.lastLat.toDoubleOrNull()
    private var posLon: Double? = prefs.lastLon.toDoubleOrNull()
    private var posAcc: Float = prefs.lastAcc
    private var posLabel: String = prefs.posLabel

    private fun deviceInfo(): Pair<Double, Boolean> {
        val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val gb = mi.totalMem / 1024.0 / 1024.0 / 1024.0
        val is64 = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()
        return gb to is64
    }

    private fun posText(): String {
        val la = posLat
        val lo = posLon
        if (la == null || lo == null) return "Position: not set"
        val acc = if (posAcc > 0f) String.format(Locale.US, " ±%.0f m", posAcc) else ""
        return String.format(Locale.US, "%.5f, %.5f%s", la, lo, acc) +
            if (posLabel.isNotBlank()) " · $posLabel" else ""
    }

    fun show() {
        val sheet = PanelSheet.create(
            context = activity,
            cancelableOnTouchOutside = false,
            onDismissed = {
                main.removeCallbacksAndMessages(null)
            }
        )

        var step = 0
        var selectedLang = prefs.language
        var selectedMode = prefs.mode
        var selectedAvatar = prefs.avatar
        var selectedDisplayMode = prefs.displayMode
        var serverUrl = prefs.serverUrl.ifBlank { PanelPrefs.BUILTIN_URLS.first() }
        var deviceId = PairDialog.defaultDeviceName(prefs)
        var room = prefs.room
        val (gb, _) = deviceInfo()
        var selectedProfile = if (prefs.setupDone) prefs.profile else "thin"
        var selectedEar = prefs.ear
        var fixedPos = prefs.fixedPosition
        var selectedPace = prefs.walkPace
        val pinnedStops = mutableSetOf<String>()
        var discoveredStops = emptyList<JSONObject>()
        var transitStatusMsg = ""
        var transitLoaded = false

        val headerSubtitleTv: TextView
        val headerRow = PanelSheet.header(
            context = activity,
            title = "Quiet Panel Setup",
            subtitle = activity.getString(R.string.link_title),
            onClose = {
                sheet.dismiss()
                onDone()
            }
        )
        headerSubtitleTv = (headerRow.getChildAt(0) as LinearLayout).getChildAt(1) as TextView
        sheet.setHeader(headerRow)

        // Step indicator strip
        val stepStrip = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }
        val stepPills = mutableListOf<TextView>()
        val stepNames = listOf("1 · Link", "2 · Hub", "3 · Location", "4 · Transit")
        stepNames.forEachIndexed { idx, name ->
            val tv = TextView(activity).apply {
                text = name
                textSize = 11f
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            stepPills.add(tv)
            stepStrip.addView(tv, LinearLayout.LayoutParams(0, dp(30), 1f).apply {
                if (idx < stepNames.lastIndex) marginEnd = dp(5)
            })
        }
        sheet.container.addView(stepStrip)

        val stepBody = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        sheet.container.addView(stepBody)

        fun field(hint: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText = EditText(activity).apply {
            setText(value)
            this.hint = hint
            textSize = 13.5f
            setSingleLine(true)
            inputType = type
            setTextColor(col(R.color.fg_primary))
            setHintTextColor(col(R.color.fg_muted))
            setBackgroundResource(R.drawable.bg_dialog_input)
            setPadding(dp(10), 0, dp(10), 0)
        }

        fun bentoBox(): LinearLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_tile)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }

        lateinit var renderStep: () -> Unit

        fun fetchStopsForStep3() {
            val cleanUrl = serverUrl.trim().trimEnd('/')
            if (cleanUrl.isBlank()) {
                transitLoaded = true
                discoveredStops = emptyList()
                transitStatusMsg = "Enter a Polaris URL in Step 1 to auto-discover nearby stops."
                if (step == 3) renderStep()
                return
            }
            val snapshot = PanelRepository.ConnectionSnapshot(
                serverUrl = cleanUrl,
                deviceId = deviceId.ifBlank { "panel" },
                lat = posLat?.toString().orEmpty(),
                lon = posLon?.toString().orEmpty(),
                useLocation = (posLat != null && posLon != null)
            )
            transitLoaded = false
            transitStatusMsg = "Discovering nearest stops…"
            if (step == 3) renderStep()

            repository.fetchTransitAsync(snapshot) { data ->
                main.post {
                    transitLoaded = true
                    val nearby = data?.optJSONArray("nearby")
                    val list = mutableListOf<JSONObject>()
                    if (nearby != null) {
                        for (i in 0 until nearby.length()) {
                            val o = nearby.optJSONObject(i) ?: continue
                            list.add(o)
                            val key = o.optString("key", "")
                            if (o.optBoolean("pinned", false) && key.isNotBlank()) {
                                pinnedStops.add(key)
                            }
                        }
                    }
                    discoveredStops = list
                    transitStatusMsg = when {
                        data == null -> "Could not reach Polaris for stop discovery."
                        list.isEmpty() -> "No nearby stops found for current position."
                        else -> "${list.size} nearby stops found · tap to pin"
                    }
                    if (step == 3) renderStep()
                }
            }
        }

        renderStep = {
            stepBody.removeAllViews()
            headerSubtitleTv.text = when (step) {
                0 -> activity.getString(R.string.link_title)
                1 -> "Step 2 of 4 · Hub & Language"
                2 -> "Step 3 of 4 · Location Mode"
                else -> "Step 4 of 4 · Transit & Pace"
            }
            stepPills.forEachIndexed { idx, tv ->
                val active = idx == step
                tv.setBackgroundResource(if (active) R.drawable.bg_pill_active else R.drawable.bg_pill)
                tv.setTextColor(col(if (active) R.color.accent else R.color.fg_muted))
            }

            when (step) {
                0 -> {
                    val linkCard = bentoBox()
                    linkCard.addView(TextView(activity).apply {
                        text = activity.getString(R.string.link_server_url)
                        textSize = 12f
                        setTextColor(col(R.color.fg_muted))
                        setPadding(0, 0, 0, dp(6))
                    })
                    val editUrl = field(
                        PanelPrefs.BUILTIN_URLS.first(),
                        serverUrl,
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                    ).apply { typeface = Typeface.MONOSPACE }
                    linkCard.addView(editUrl, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply {
                        bottomMargin = dp(10)
                    })

                    linkCard.addView(TextView(activity).apply {
                        text = activity.getString(R.string.link_device_name)
                        textSize = 12f
                        setTextColor(col(R.color.fg_muted))
                        setPadding(0, 0, 0, dp(6))
                    })
                    val editName = field("op6t", deviceId).apply { typeface = Typeface.MONOSPACE }
                    linkCard.addView(editName, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply {
                        bottomMargin = dp(4)
                    })
                    linkCard.addView(TextView(activity).apply {
                        text = activity.getString(R.string.link_name_hint)
                        textSize = 11.5f
                        setTextColor(col(R.color.fg_muted))
                        setPadding(0, 0, 0, dp(10))
                    })

                    linkCard.addView(TextView(activity).apply {
                        text = activity.getString(R.string.link_code)
                        textSize = 12f
                        setTextColor(col(R.color.fg_muted))
                        setPadding(0, 0, 0, dp(6))
                    })
                    val editCode = field("123456", "", InputType.TYPE_CLASS_NUMBER).apply {
                        typeface = Typeface.MONOSPACE
                        filters = arrayOf(InputFilter.LengthFilter(6))
                    }
                    linkCard.addView(editCode, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)))

                    val errTv = TextView(activity).apply {
                        textSize = 12f
                        setTextColor(col(R.color.danger_text))
                        visibility = View.GONE
                        setPadding(0, dp(8), 0, 0)
                    }
                    linkCard.addView(errTv)
                    stepBody.addView(linkCard)

                    val footer = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.END
                    }
                    footer.addView(
                        PanelSheet.pill(activity, activity.getString(R.string.link_skip), active = false) {
                            serverUrl = editUrl.text.toString().trim().ifBlank { serverUrl }
                            deviceId = editName.text.toString().trim().ifBlank { deviceId }
                            step = 1
                            renderStep()
                        }.apply { setPadding(dp(16), 0, dp(16), 0) },
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(8) }
                    )
                    lateinit var linkBtn: TextView
                    linkBtn = PanelSheet.pill(activity, activity.getString(R.string.link_submit), active = true) {
                        val u = editUrl.text.toString().trim()
                        val n = editName.text.toString().trim()
                        val c = editCode.text.toString().trim()
                        if (u.isBlank() || n.isBlank() || c.length != 6) {
                            errTv.text = "Enter server URL, device name, and 6-digit code."
                            errTv.visibility = View.VISIBLE
                            return@pill
                        }
                        errTv.visibility = View.GONE
                        linkBtn.isEnabled = false
                        linkBtn.text = "Linking…"
                        repository.pairDeviceAsync(u, c, n) { res ->
                            main.post {
                                if (!res.ok) {
                                    linkBtn.isEnabled = true
                                    linkBtn.text = activity.getString(R.string.link_submit)
                                    errTv.text = res.error
                                    errTv.visibility = View.VISIBLE
                                    return@post
                                }
                                serverUrl = u
                                deviceId = res.deviceId
                                prefs.serverUrl = u
                                prefs.panelToken = res.token
                                prefs.deviceId = res.deviceId
                                prefs.accountUserJson = res.userJson?.toString().orEmpty()
                                prefs.experimentOff = res.experimentOff
                                prefs.needsRelink = false

                                repository.fetchProfileAsync { settings, _, _ ->
                                    val restored = if (settings != null) prefs.applyProfile(settings) else emptySet()
                                    main.post {
                                        selectedLang = prefs.language
                                        selectedMode = prefs.effectiveMode
                                        selectedDisplayMode = prefs.displayMode
                                        room = prefs.room
                                        selectedProfile = prefs.profile
                                        fixedPos = prefs.fixedPosition
                                        selectedPace = prefs.walkPace
                                        posLabel = prefs.posLabel
                                        posLat = prefs.standaloneLat.toDoubleOrNull() ?: posLat
                                        posLon = prefs.standaloneLon.toDoubleOrNull() ?: posLon

                                        val skipHub = restored.any { it in setOf("voice_lang", "display_mode", "profile", "room", "mode") }
                                        val skipLoc = restored.any { it in setOf("fixed_position", "pos_label", "standalone_lat", "standalone_lon") }
                                        val skipTransit = restored.any { it in setOf("walk_pace", "transit_start_h", "transit_hidden_lines") }

                                        val nextStep = when {
                                            !skipHub -> 1
                                            !skipLoc -> 2
                                            !skipTransit -> 3
                                            else -> 4
                                        }
                                        if (nextStep == 4) {
                                            prefs.setupDone = true
                                            sheet.dismiss()
                                            onDone()
                                        } else {
                                            step = nextStep
                                            if (step == 3) fetchStopsForStep3()
                                            renderStep()
                                        }
                                    }
                                }
                            }
                        }
                    }.apply {
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(dp(20), 0, dp(20), 0)
                    }
                    footer.addView(linkBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)))
                    stepBody.addView(footer)
                }

                1 -> {
                    val langCard = bentoBox()
                    langCard.addView(TextView(activity).apply {
                        text = "Voice & Display Language"
                        textSize = 12f
                        setTextColor(col(R.color.fg_muted))
                        setPadding(0, 0, 0, dp(6))
                    })
                    val langRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    val langOptions = listOf("English" to "en", "Deutsch" to "de")
                    val langViews = mutableListOf<Pair<String, TextView>>()
                    fun syncLang() {
                        langViews.forEach { (code, tv) ->
                            val active = code == selectedLang
                            tv.setBackgroundResource(if (active) R.drawable.bg_pill_active else R.drawable.bg_pill)
                            tv.setTextColor(col(if (active) R.color.accent else R.color.fg_soft))
                        }
                    }
                    langOptions.forEachIndexed { idx, (label, code) ->
                        val p = TextView(activity).apply {
                            text = label
                            textSize = 13f
                            gravity = Gravity.CENTER
                            setOnClickListener { v ->
                                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                selectedLang = code
                                syncLang()
                            }
                        }
                        langViews.add(code to p)
                        langRow.addView(p, LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                            if (idx == 0) marginEnd = dp(8)
                        })
                    }
                    syncLang()
                    langCard.addView(langRow)
                    val detectedPanel = DisplayProfileManager.detectPanel(activity)
                    fun displayModeLabel(mode: String): String = when (mode) {
                        "oled" -> "Display: OLED (manual)"
                        "lcd" -> "Display: LCD (manual)"
                        else -> "Display: Auto · ${detectedPanel.type.name} (${detectedPanel.reason})"
                    }
                    lateinit var dispPill: TextView
                    dispPill = PanelSheet.pill(activity, displayModeLabel(selectedDisplayMode), active = false) {
                        selectedDisplayMode = when (selectedDisplayMode) {
                            "auto" -> "oled"
                            "oled" -> "lcd"
                            else -> "auto"
                        }
                        dispPill.text = displayModeLabel(selectedDisplayMode)
                    }.apply {
                        textSize = 11.5f
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(34)
                        ).apply {
                            topMargin = dp(8)
                        }
                    }
                    langCard.addView(dispPill)
                    stepBody.addView(langCard)

                    val hubCard = bentoBox()
                    hubCard.addView(TextView(activity).apply {
                        text = "Polaris Hub URL"
                        textSize = 12f
                        setTextColor(col(R.color.fg_muted))
                        setPadding(0, 0, 0, dp(6))
                    })
                    val urlRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val editUrl = field(
                        "https://polaris.tailnet.ts.net",
                        serverUrl,
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                    ).apply {
                        typeface = Typeface.MONOSPACE
                    }
                    val testRes = TextView(activity).apply {
                        textSize = 11.5f
                        typeface = Typeface.MONOSPACE
                        setTextColor(col(R.color.fg_muted))
                        visibility = View.GONE
                        setPadding(0, dp(6), 0, 0)
                    }
                    val testBtn = PanelSheet.pill(activity, "Test", active = true) {
                        testRes.visibility = View.VISIBLE
                        testRes.setTextColor(col(R.color.fg_muted))
                        testRes.text = "Testing…"
                        repository.testConnectionAsync(editUrl.text.toString()) { ok, msg ->
                            main.post {
                                testRes.setTextColor(col(if (ok) R.color.emerald else R.color.danger_text))
                                testRes.text = (if (ok) "✓ " else "✗ ") + msg
                            }
                        }
                    }.apply {
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(dp(14), 0, dp(14), 0)
                    }
                    urlRow.addView(editUrl, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(8) })
                    urlRow.addView(testBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
                    hubCard.addView(urlRow)
                    hubCard.addView(testRes)

                    hubCard.addView(TextView(activity).apply {
                        text = "Device ID & Room"
                        textSize = 12f
                        setTextColor(col(R.color.fg_muted))
                        setPadding(0, dp(10), 0, dp(6))
                    })
                    val idRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    val editId = field("Device ID (e.g. oneplus-6t)", deviceId)
                    val editRoom = field("Room (optional)", room)
                    idRow.addView(editId, LinearLayout.LayoutParams(0, dp(40), 1.15f).apply { marginEnd = dp(6) })
                    idRow.addView(editRoom, LinearLayout.LayoutParams(0, dp(40), 1f))
                    hubCard.addView(idRow)

                    hubCard.addView(TextView(activity).apply {
                        text = String.format(
                            Locale.US,
                            "%s (%.1f GB RAM)",
                            activity.getString(R.string.set_ear),
                            gb
                        )
                        textSize = 11.5f
                        setTextColor(col(R.color.fg_muted))
                        setPadding(0, dp(10), 0, dp(6))
                    })
                    val profRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    val profOpts = listOf(activity.getString(R.string.set_ear_auto) to "auto", activity.getString(R.string.set_ear_device) to "device", activity.getString(R.string.set_ear_server) to "server")
                    val profViews = mutableListOf<Pair<String, TextView>>()
                    fun syncProf() {
                        profViews.forEach { (p, tv) ->
                            val active = p == selectedEar
                            tv.setBackgroundResource(if (active) R.drawable.bg_pill_active else R.drawable.bg_pill)
                            tv.setTextColor(col(if (active) R.color.accent else R.color.fg_soft))
                        }
                    }
                    profOpts.forEachIndexed { idx, (label, key) ->
                        val tv = TextView(activity).apply {
                            text = label
                            textSize = 12.5f
                            gravity = Gravity.CENTER
                            setOnClickListener { v ->
                                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                selectedEar = key
                                syncProf()
                            }
                        }
                        profViews.add(key to tv)
                        profRow.addView(tv, LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                            if (idx < profOpts.lastIndex) marginEnd = dp(8)
                        })
                    }
                    syncProf()
                    hubCard.addView(profRow)
                    hubCard.addView(TextView(activity).apply {
                        text = activity.getString(R.string.set_ear_note)
                        textSize = 11.5f
                        setTextColor(col(R.color.fg_muted))
                        setPadding(0, dp(6), 0, 0)
                    })

                    hubCard.addView(TextView(activity).apply {
                        text = "Who uses this panel?"
                        textSize = 11.5f
                        setTextColor(col(R.color.fg_muted))
                        setPadding(0, dp(10), 0, dp(6))
                    })
                    val useModeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    val useModeOpts = listOf("Everyday (casual)" to "casual", "Developer" to "dev")
                    val useModeViews = mutableListOf<Pair<String, TextView>>()
                    fun syncUseMode() {
                        useModeViews.forEach { (m, tv) ->
                            val active = m == selectedMode
                            tv.setBackgroundResource(if (active) R.drawable.bg_pill_active else R.drawable.bg_pill)
                            tv.setTextColor(col(if (active) R.color.accent else R.color.fg_soft))
                        }
                    }
                    useModeOpts.forEachIndexed { idx, (label, key) ->
                        val tv = TextView(activity).apply {
                            text = label
                            textSize = 12.5f
                            gravity = Gravity.CENTER
                            setOnClickListener { v ->
                                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                selectedMode = key
                                syncUseMode()
                            }
                        }
                        useModeViews.add(key to tv)
                        useModeRow.addView(tv, LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                            if (idx == 0) marginEnd = dp(8)
                        })
                    }
                    syncUseMode()
                    hubCard.addView(useModeRow)
                    hubCard.addView(AvatarPicker.row(activity, selectedAvatar) { selectedAvatar = it })
                    stepBody.addView(hubCard)

                    val errTv = TextView(activity).apply {
                        textSize = 12f
                        setTextColor(col(R.color.danger_text))
                        visibility = View.GONE
                        setPadding(0, 0, 0, dp(8))
                    }
                    stepBody.addView(errTv)

                    val footer = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.END
                    }
                    footer.addView(
                        PanelSheet.pill(activity, "Later", active = false) {
                            sheet.dismiss()
                            onDone()
                        }.apply { setPadding(dp(16), 0, dp(16), 0) },
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(8) }
                    )
                    footer.addView(
                        PanelSheet.pill(activity, "Next ›", active = true) {
                            val u = editUrl.text.toString().trim()
                            val d = editId.text.toString().trim()
                            if (d.isBlank()) {
                                errTv.text = "Device ID is required (e.g. living-panel)"
                                errTv.visibility = View.VISIBLE
                                return@pill
                            }
                            serverUrl = u
                            deviceId = d
                            room = editRoom.text.toString().trim()
                            step = 2
                            renderStep()
                        }.apply {
                            typeface = Typeface.DEFAULT_BOLD
                            setPadding(dp(20), 0, dp(20), 0)
                        },
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38))
                    )
                    stepBody.addView(footer)
                }

                2 -> {
                    val locCard = bentoBox()
                    locCard.addView(TextView(activity).apply {
                        text = "Location Mode"
                        textSize = 12f
                        setTextColor(col(R.color.fg_muted))
                        setPadding(0, 0, 0, dp(6))
                    })
                    val modeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    val modeOpts = listOf("Use GPS / Network" to false, "Fixed Location" to true)
                    val modeViews = mutableListOf<Pair<Boolean, TextView>>()
                    fun syncMode() {
                        modeViews.forEach { (isFixed, tv) ->
                            val active = isFixed == fixedPos
                            tv.setBackgroundResource(if (active) R.drawable.bg_pill_active else R.drawable.bg_pill)
                            tv.setTextColor(col(if (active) R.color.accent else R.color.fg_soft))
                        }
                    }
                    modeOpts.forEachIndexed { idx, (label, isFixed) ->
                        val tv = TextView(activity).apply {
                            text = label
                            textSize = 12.5f
                            gravity = Gravity.CENTER
                            setOnClickListener { v ->
                                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                fixedPos = isFixed
                                syncMode()
                            }
                        }
                        modeViews.add(isFixed to tv)
                        modeRow.addView(tv, LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                            if (idx == 0) marginEnd = dp(8)
                        })
                    }
                    syncMode()
                    locCard.addView(modeRow)

                    val posInfo = TextView(activity).apply {
                        text = posText()
                        textSize = 12.5f
                        typeface = Typeface.MONOSPACE
                        setTextColor(col(R.color.fg_soft))
                        setBackgroundResource(R.drawable.bg_callout)
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            topMargin = dp(10)
                        }
                    }
                    locCard.addView(posInfo)

                    val gpsStatus = TextView(activity).apply {
                        textSize = 11.5f
                        setTextColor(col(R.color.fg_muted))
                        visibility = View.GONE
                        setPadding(0, dp(6), 0, 0)
                    }
                    locCard.addView(
                        PanelSheet.pill(activity, "Use GPS here now", active = false) {
                            val fine = ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                            if (!fine) {
                                ActivityCompat.requestPermissions(
                                    activity,
                                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                                    43
                                )
                                gpsStatus.text = "Allow location permission, then tap again."
                                gpsStatus.visibility = View.VISIBLE
                                return@pill
                            }
                            gpsStatus.text = "Searching for GPS/network fix…"
                            gpsStatus.visibility = View.VISIBLE
                            location.bestFix(45_000L, { l ->
                                main.post { gpsStatus.text = String.format(Locale.US, "±%.0f m (%s)…", l.accuracy, l.provider) }
                            }) { l ->
                                main.post {
                                    if (l == null) {
                                        gpsStatus.text = "No fix yet. Turn on location or search an address below."
                                        return@post
                                    }
                                    posLat = l.latitude
                                    posLon = l.longitude
                                    posAcc = l.accuracy
                                    posLabel = "GPS fix"
                                    gpsStatus.text = if (l.accuracy <= 30f) "✓ Good GPS fix" else "Fix ±${l.accuracy.toInt()} m"
                                    posInfo.text = posText()
                                }
                            }
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                dp(36)
                            ).apply {
                                topMargin = dp(10)
                            }
                        }
                    )
                    locCard.addView(gpsStatus)

                    locCard.addView(TextView(activity).apply {
                        text = "Fixed Location Address"
                        textSize = 12f
                        setTextColor(col(R.color.fg_muted))
                        setPadding(0, dp(10), 0, dp(6))
                    })
                    val addrRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val editAddr = field("Street & city (e.g. Paul-Gossen-Str. 10, Erlangen)", "")
                    val resultsBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    val searchBtn = PanelSheet.pill(activity, "Search", active = true) {
                        resultsBox.removeAllViews()
                        resultsBox.addView(TextView(activity).apply {
                            text = "Searching…"
                            textSize = 12f
                            setTextColor(col(R.color.fg_muted))
                            setPadding(0, dp(6), 0, 0)
                        })
                        repository.geocodeAsync(editAddr.text.toString(), serverUrl) { list ->
                            main.post {
                                resultsBox.removeAllViews()
                                if (list.isEmpty()) {
                                    resultsBox.addView(TextView(activity).apply {
                                        text = "No address matches found (Polaris required for address lookup)."
                                        textSize = 12f
                                        setTextColor(col(R.color.fg_muted))
                                        setPadding(0, dp(6), 0, 0)
                                    })
                                } else {
                                    list.take(4).forEach { (name, la, lo) ->
                                        resultsBox.addView(TextView(activity).apply {
                                            text = name
                                            textSize = 12.5f
                                            setTextColor(col(R.color.fg_primary))
                                            setBackgroundResource(R.drawable.bg_callout)
                                            setPadding(dp(10), dp(8), dp(10), dp(8))
                                            layoutParams = LinearLayout.LayoutParams(
                                                LinearLayout.LayoutParams.MATCH_PARENT,
                                                LinearLayout.LayoutParams.WRAP_CONTENT
                                            ).apply { topMargin = dp(6) }
                                            setOnClickListener {
                                                posLat = la
                                                posLon = lo
                                                posAcc = 0f
                                                posLabel = name.take(80)
                                                fixedPos = true
                                                syncMode()
                                                posInfo.text = posText()
                                                resultsBox.removeAllViews()
                                            }
                                        })
                                    }
                                }
                            }
                        }
                    }.apply {
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(dp(14), 0, dp(14), 0)
                    }
                    addrRow.addView(editAddr, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(8) })
                    addrRow.addView(searchBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
                    locCard.addView(addrRow)
                    locCard.addView(resultsBox)
                    stepBody.addView(locCard)

                    val errTv = TextView(activity).apply {
                        textSize = 12f
                        setTextColor(col(R.color.danger_text))
                        visibility = View.GONE
                        setPadding(0, 0, 0, dp(8))
                    }
                    stepBody.addView(errTv)

                    val footer = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.END
                    }
                    footer.addView(
                        PanelSheet.pill(activity, "‹ Back", active = false) {
                            step = 1
                            renderStep()
                        }.apply { setPadding(dp(16), 0, dp(16), 0) },
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(8) }
                    )
                    footer.addView(
                        PanelSheet.pill(activity, "Next ›", active = true) {
                            if (fixedPos && (posLat == null || posLon == null)) {
                                errTv.text = "Set a fixed address/GPS fix or choose Use GPS / Network."
                                errTv.visibility = View.VISIBLE
                                return@pill
                            }
                            step = 3
                            fetchStopsForStep3()
                        }.apply {
                            typeface = Typeface.DEFAULT_BOLD
                            setPadding(dp(20), 0, dp(20), 0)
                        },
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38))
                    )
                    stepBody.addView(footer)
                }

                else -> {
                    val transitCard = bentoBox()
                    val headRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, 0, 0, dp(8))
                    }
                    headRow.addView(TextView(activity).apply {
                        text = if (transitStatusMsg.isNotBlank()) transitStatusMsg else "Nearby Transit Stops"
                        textSize = 12f
                        setTextColor(col(R.color.fg_muted))
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    headRow.addView(PanelSheet.iconButton(activity, R.drawable.ic_reload, "Refresh stops") {
                        fetchStopsForStep3()
                    }, LinearLayout.LayoutParams(dp(34), dp(32)))
                    transitCard.addView(headRow)

                    if (!transitLoaded) {
                        transitCard.addView(TextView(activity).apply {
                            text = "Scanning nearby stops…"
                            textSize = 13f
                            setTextColor(col(R.color.fg_soft))
                            setPadding(0, dp(4), 0, dp(4))
                        })
                    } else if (discoveredStops.isEmpty()) {
                        transitCard.addView(TextView(activity).apply {
                            text = "You can pin stops anytime from the live Departures board."
                            textSize = 12.5f
                            setTextColor(col(R.color.fg_soft))
                            setPadding(0, dp(4), 0, dp(4))
                        })
                    } else {
                        discoveredStops.take(6).forEachIndexed { idx, s ->
                            val key = s.optString("key", "")
                            val name = s.optString("name", key)
                            val walkMin = s.optInt("walk_min", 0)
                            val checked = key in pinnedStops

                            val stopRow = LinearLayout(activity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setBackgroundResource(R.drawable.bg_callout)
                                setPadding(dp(10), dp(8), dp(10), dp(8))
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply {
                                    if (idx < minOf(discoveredStops.size, 6) - 1) bottomMargin = dp(6)
                                }
                            }

                            val box = FrameLayout(activity).apply {
                                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(10) }
                            }
                            val checkImg = ImageView(activity).apply {
                                setImageResource(R.drawable.ic_check)
                                setPadding(dp(3), dp(3), dp(3), dp(3))
                            }
                            box.addView(checkImg)

                            fun syncBox(isPinned: Boolean) {
                                box.background = GradientDrawable().apply {
                                    cornerRadius = dp(5).toFloat()
                                    if (isPinned) {
                                        setColor(col(R.color.accent))
                                        setStroke(dp(1), col(R.color.accent))
                                    } else {
                                        setColor(0x00000000)
                                        setStroke(dp(1), col(R.color.fg_muted))
                                    }
                                }
                                checkImg.visibility = if (isPinned) View.VISIBLE else View.INVISIBLE
                                ImageViewCompat.setImageTintList(checkImg, ColorStateList.valueOf(col(R.color.bg_day)))
                            }
                            syncBox(checked)

                            stopRow.addView(box)
                            stopRow.addView(TextView(activity).apply {
                                text = name
                                textSize = 13f
                                setTextColor(col(R.color.fg_primary))
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            })
                            if (walkMin > 0) {
                                stopRow.addView(TextView(activity).apply {
                                    text = "${walkMin}m"
                                    textSize = 11.5f
                                    typeface = Typeface.MONOSPACE
                                    setTextColor(col(R.color.fg_muted))
                                })
                            }
                            stopRow.setOnClickListener {
                                if (key.isBlank()) return@setOnClickListener
                                stopRow.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                val next = key !in pinnedStops
                                if (next) pinnedStops.add(key) else pinnedStops.remove(key)
                                syncBox(next)
                            }
                            transitCard.addView(stopRow)
                        }
                    }

                    transitCard.addView(TextView(activity).apply {
                        text = "Walking Pace"
                        textSize = 12f
                        setTextColor(col(R.color.fg_muted))
                        setPadding(0, dp(12), 0, dp(6))
                    })
                    val paceRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    val paceOpts = listOf("Relaxed" to "relaxed", "Normal" to "normal", "Brisk" to "brisk")
                    val paceViews = mutableListOf<Pair<String, TextView>>()
                    fun syncPace() {
                        paceViews.forEach { (key, tv) ->
                            val active = key == selectedPace
                            tv.setBackgroundResource(if (active) R.drawable.bg_pill_active else R.drawable.bg_pill)
                            tv.setTextColor(col(if (active) R.color.accent else R.color.fg_soft))
                        }
                    }
                    paceOpts.forEachIndexed { idx, (label, key) ->
                        val tv = TextView(activity).apply {
                            text = label
                            textSize = 12f
                            gravity = Gravity.CENTER
                            setOnClickListener { v ->
                                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                selectedPace = key
                                syncPace()
                            }
                        }
                        paceViews.add(key to tv)
                        paceRow.addView(tv, LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                            if (idx < paceOpts.lastIndex) marginEnd = dp(6)
                        })
                    }
                    syncPace()
                    transitCard.addView(paceRow)
                    stepBody.addView(transitCard)

                    val footer = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.END
                    }
                    footer.addView(
                        PanelSheet.pill(activity, "‹ Back", active = false) {
                            step = 2
                            renderStep()
                        }.apply { setPadding(dp(16), 0, dp(16), 0) },
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(8) }
                    )
                    footer.addView(
                        PanelSheet.pill(activity, "Finish Setup", active = true) {
                            prefs.serverUrl = serverUrl
                            prefs.deviceId = deviceId.ifBlank { "panel" }
                            prefs.room = room
                            prefs.profile = selectedProfile
                            prefs.ear = selectedEar
                            prefs.language = selectedLang
                            if (prefs.accountMode == null) {
                                prefs.mode = selectedMode
                            }
                            prefs.displayMode = selectedDisplayMode
                            prefs.shareWakeAudio = (prefs.effectiveMode == "dev")
                            prefs.avatar = selectedAvatar
                            prefs.fixedPosition = fixedPos
                            prefs.useLocation = true
                            prefs.walkPace = selectedPace

                            val body = JSONObject()
                                .put("profile", prefs.profile)
                                .put("room", prefs.room)
                                .put("lang", prefs.language)
                                .put("pace", prefs.walkPace)
                            if (prefs.accountMode == null) {
                                body.put("mode", prefs.mode)
                            }
                            if (pinnedStops.isNotEmpty()) {
                                body.put("pins", JSONArray(pinnedStops.toList()))
                            }
                            val la = posLat
                            val lo = posLon
                            if (fixedPos && la != null && lo != null) {
                                location.storeFixed(la, lo, posAcc, posLabel)
                                body.put(
                                    "position",
                                    JSONObject()
                                        .put("lat", la)
                                        .put("lon", lo)
                                        .put("acc", posAcc.toDouble())
                                        .put("fixed", true)
                                        .put("label", posLabel)
                                )
                            } else {
                                body.put("position", JSONObject.NULL)
                            }
                            prefs.setupDone = true
                            repository.setDevicePrefsAsync(body)
                            if (prefs.panelToken.isNotBlank()) {
                                repository.uploadProfileAsync(force = true)
                            }
                            sheet.dismiss()
                            onDone()
                        }.apply {
                            typeface = Typeface.DEFAULT_BOLD
                            setPadding(dp(20), 0, dp(20), 0)
                        },
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38))
                    )
                    stepBody.addView(footer)
                }
            }
        }

        renderStep()
        sheet.dialog.show()
    }
}
