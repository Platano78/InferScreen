package app.inferscreen.ui

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.inferscreen.R
import app.inferscreen.config.ConfigStore
import app.inferscreen.config.SettingsCurrent
import app.inferscreen.config.SettingsField
import app.inferscreen.config.SettingsForm
import app.inferscreen.config.SettingsInput
import app.inferscreen.config.SettingsPlan
import app.inferscreen.config.SettingsResult
import app.inferscreen.config.SourceKind
import app.inferscreen.config.offeredLooks
import app.inferscreen.config.offeredSources
import app.inferscreen.owner.OwnerArrivalPolicy
import app.inferscreen.owner.PresenceThresholds
import androidx.core.content.ContextCompat
import java.io.File
import java.util.TimeZone

/** D2: first-run / settings screen -- reachable on first run (no config yet), from the settings gear
 *  and from a 3 s hold on the top strip (MainActivity). A thin view binder: all validation and
 *  "what changed" logic lives in [SettingsForm] (pure, JVM-tested). Reject-don't-rewrite: an invalid
 *  non-blank field blocks SAVE, shows its own error, and nothing at all is written; the raw input is
 *  left exactly as typed. Blank means off.
 *
 *  Every field is PREFILLED from storage on construction, so "reopen, don't touch anything, press
 *  SAVE" is a no-op rather than a wipe (SettingsForm reports no change, MainActivity applies nothing).
 *  [onCancelled] closes the screen without reading any field or touching storage. Chips and scene
 *  cards only change the held selection; nothing is written until SAVE. */
class SetupScreen(
    root: View,
    private val configStore: ConfigStore,
    private val filesDir: File? = null,
    private val onSaved: (SettingsPlan) -> Unit,
    private val onCancelled: () -> Unit = {},
    private val requestBluetooth: () -> Unit = {},
    /** A deliberate tap on a PERMISSIONS row's ALLOW; MainActivity makes the system request. Never called otherwise (R5). */
    private val requestPermissions: (Array<String>, Int) -> Unit = { _, _ -> },
) {
    private val ctx = root.context
    private val dp = ctx.resources.displayMetrics.density
    private val input = root.findViewById<EditText>(R.id.setupUrlInput)
    private val error = root.findViewById<TextView>(R.id.setupError)
    private val voiceInput = root.findViewById<EditText>(R.id.setupVoiceUrlInput)
    private val voiceError = root.findViewById<TextView>(R.id.setupVoiceError)
    private val tokenInput = root.findViewById<EditText>(R.id.setupTokenInput)
    private val cockpitInput = root.findViewById<EditText>(R.id.setupCockpitUrlInput)
    private val cockpitError = root.findViewById<TextView>(R.id.setupCockpitUrlError)
    private val cockpitTokenInput = root.findViewById<EditText>(R.id.setupCockpitTokenInput)
    private val shelfInput = root.findViewById<EditText>(R.id.setupShelfUrlInput)
    private val shelfError = root.findViewById<TextView>(R.id.setupShelfUrlError)
    private val locationInput = root.findViewById<EditText>(R.id.setupLocationInput)
    private val locationError = root.findViewById<TextView>(R.id.setupLocationError)
    private val ownerInput = root.findViewById<EditText>(R.id.setupOwnerInput)
    private val ownerError = root.findViewById<TextView>(R.id.setupOwnerError)
    private val signalInput = root.findViewById<EditText>(R.id.setupSignalInput)
    private val signalError = root.findViewById<TextView>(R.id.setupSignalError)
    private val status = root.findViewById<TextView>(R.id.setupStatus)
    private val title = root.findViewById<TextView>(R.id.setupTitle)
    private val connectButton = root.findViewById<Button>(R.id.setupConnectButton)
    private val cancelButton = root.findViewById<Button>(R.id.setupCancelButton)
    private val scroll = root.findViewById<ScrollView>(R.id.setupScroll)
    private val bondedRow = root.findViewById<LinearLayout>(R.id.setupBondedRow)
    private val bondedScroll = root.findViewById<View>(R.id.setupBondedScroll)
    private val bondedNote = root.findViewById<TextView>(R.id.setupBondedNote)
    private val bluetoothAllow = root.findViewById<Button>(R.id.setupBluetoothAllow)
    private val permissionsLabel = root.findViewById<View>(R.id.setupPermissionsLabel)
    private val permissionsBox = root.findViewById<LinearLayout>(R.id.setupPermissionsBox)
    /** The `open` flavor: only the source chooser (servers box and error), the look row and the theme row are
     *  shown; every other row is GONE and is neither read nor written by SAVE. See [hideRowsForPublicBuild]. */
    private val publicBuild = app.inferscreen.BuildConfig.PUBLIC_BUILD
    private val permissionRows = if (publicBuild) emptyList() else PermissionRows.rows(Build.VERSION.SDK_INT, app.inferscreen.BuildConfig.WALL_PANEL)
    /** Rows answered denied-forever by a result that arrived while this screen was open (never set before the first ask). */
    private val permissionForever = HashSet<PermissionRows.Kind>()
    private val themeNote = root.findViewById<View>(R.id.setupThemeNote)
    private val sceneLabel = root.findViewById<View>(R.id.setupSceneLabel)
    private val sceneScroll = root.findViewById<View>(R.id.setupSceneScroll)
    private val importBox = root.findViewById<LinearLayout>(R.id.setupImportBox)
    private val shelfBox = root.findViewById<LinearLayout>(R.id.setupShelfBox)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var importCandidates: List<ImportCandidate> = emptyList()
    private val importing = HashSet<String>()
    /** Main thread only. MainActivity builds a new SetupScreen over the same views on every open, so a dead
     *  instance must never touch them: set by [dispose] before the next one is built or the screen closes. */
    private var disposed = false

    /** Mark this instance dead. A running import still finishes (it is file work); its UI posts are dropped. */
    fun dispose() { disposed = true }

    private companion object {
        /** One import at a time across all instances: two same-id imports would race on .staging-<id>. */
        val importRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    }
    private val importNotes = HashMap<String, Pair<String, Boolean>>()

    /** Slice S: the id held by the cards. Nothing is written until SAVE; CANCEL never reads it. */
    private var selectedScene: String? = null
    private var initialScene: String? = null
    private val cards = HashMap<String, View>()
    private val rootView = root
    private var selectedPresenter: PresenterKind = configStore.getPresenterKind(publicBuild)
    private var selectedTheme: ThemeKind = configStore.getThemeKind()
    private val presenterChips = HashMap<PresenterKind, TextView>()

    /** Slice 5: the data source chooser. Built in code (no layout change): a chip row and a llama.cpp field
     *  inserted around the fleet URL box, which shows only for the fleet feed. */
    private var selectedSource: SourceKind = configStore.getSourceKind(publicBuild)
    private val sourceChips = HashMap<SourceKind, TextView>()
    private val sourceNote = TextView(ctx).apply { textSize = 12f; setTextColor(ContextCompat.getColor(ctx, R.color.fg_dim)) }
    private val llamaInput = EditText(ctx).apply {
        hint = "http://10.0.1.50:8080=desk, http://..."
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        setTextColor(ContextCompat.getColor(ctx, R.color.fg_primary))
        setHintTextColor(ContextCompat.getColor(ctx, R.color.fg_faint))
    }
    private val llamaError = TextView(ctx).apply {
        textSize = 12f; setTextColor(ContextCompat.getColor(ctx, R.color.warn_hot)); visibility = View.GONE
    }
    /** Off by default. Shown only while the direct-servers source is selected. */
    private val allowControl = CheckBox(ctx).apply {
        setText(R.string.setup_allow_control)
        setTextColor(ContextCompat.getColor(ctx, R.color.fg_primary))
        isChecked = configStore.getAllowModelControl()
    }
    private val allowControlHelp = TextView(ctx).apply {
        setText(R.string.setup_allow_control_help); textSize = 12f; setTextColor(ContextCompat.getColor(ctx, R.color.fg_dim))
    }
    private val themeChips = HashMap<ThemeKind, TextView>()
    /** The views [hideRowsForPublicBuild] leaves showing; filled while the rows are built. */
    private val publicKeep = HashSet<View>()

    /** Shelf state. Main thread only; the background threads post their results. */
    private var shelfPacks: List<ShelfPack> = emptyList()
    private var shelfSkipped: List<ShelfSkip> = emptyList()
    private var shelfStates: Map<String, ShelfState> = emptyMap()
    private var shelfFetching = false
    private var shelfLine: Pair<String, Boolean>? = null
    private var shelfDownloading: String? = null
    private val shelfNotes = HashMap<String, Pair<String, Boolean>>()

    private val errorViews: Map<SettingsField, Pair<EditText, TextView>> = mapOf(
        SettingsField.BASE_URL to (input to error),
        SettingsField.VOICE_URL to (voiceInput to voiceError),
        SettingsField.COCKPIT_URL to (cockpitInput to cockpitError),
        SettingsField.SHELF_URL to (shelfInput to shelfError),
        SettingsField.LOCATION to (locationInput to locationError),
        SettingsField.OWNER_PHONE to (ownerInput to ownerError),
        SettingsField.PHONE_SIGNAL to (signalInput to signalError),
        SettingsField.LLAMA_ENDPOINTS to (llamaInput to llamaError),
    )
    private val errorText = mapOf(
        SettingsField.BASE_URL to R.string.setup_error_invalid,
        SettingsField.VOICE_URL to R.string.setup_voice_error_invalid,
        SettingsField.COCKPIT_URL to R.string.setup_cockpit_error_invalid,
        SettingsField.SHELF_URL to R.string.setup_shelf_error_invalid,
        SettingsField.LOCATION to R.string.setup_location_error_invalid,
        SettingsField.OWNER_PHONE to R.string.setup_owner_error_invalid,
        SettingsField.PHONE_SIGNAL to R.string.setup_signal_error_invalid,
        SettingsField.LLAMA_ENDPOINTS to R.string.setup_error_invalid,
    )

    /** What storage held when the screen opened: the baseline every change is measured against. */
    private val current: SettingsCurrent

    // All state must be declared above this init block: init runs buildShelfRows() and friends, and a property declared below it is still null here (settings crashed on open with a stored shelf_url).
    init {
        // The stored kind, not the build's reading of it: in the public build a never-saved FLEET_STATE reads as
        // local servers, which must not make a first run look configured.
        val hasConfig = configStore.getBaseUrl() != null || configStore.getSourceKind() != SourceKind.FLEET_STATE ||
            (publicBuild && !configStore.getLlamaEndpoints().isNullOrBlank())
        // min(560dp, screen width - 48dp): room for five presenter chips on both devices.
        root.findViewById<View>(R.id.setupColumn).let { col ->
            col.layoutParams = col.layoutParams.apply { width = minOf((560 * dp).toInt(), ctx.resources.displayMetrics.widthPixels - (48 * dp).toInt()) }
        }
        val dir = filesDir
        val location = dir?.let { GeoPoint.load(it) }
        val owner = dir?.let { OwnerArrivalPolicy.loadOwnerAddress(it) }
        val thresholds = dir?.let { PresenceThresholds.load(it) }
        initialScene = dir?.let { SceneLocator.activeId(it) }
        selectedScene = initialScene
        current = SettingsCurrent(
            baseUrl = configStore.getBaseUrl(), voiceUrl = configStore.getVoiceUrl(), voiceToken = configStore.getVoiceToken(),
            cockpitUrl = configStore.getCockpitUrl(), cockpitToken = configStore.getCockpitToken(),
            shelfUrl = configStore.getShelfUrl(),
            presenter = selectedPresenter, theme = selectedTheme, location = location, ownerAddress = owner, scene = initialScene, thresholds = thresholds,
            sourceKind = selectedSource, llamaEndpoints = configStore.getLlamaEndpoints(),
            allowModelControl = configStore.getAllowModelControl(),
        )
        status.visibility = View.GONE
        title.setText(if (hasConfig) R.string.setup_title_settings else if (publicBuild) R.string.setup_title_public else R.string.setup_title)
        connectButton.setText(if (hasConfig) R.string.setup_save else R.string.setup_connect)
        input.setText(configStore.getBaseUrl() ?: "")
        llamaInput.setText(configStore.getLlamaEndpoints() ?: "")
        buildSourceRow()
        if (!publicBuild) {
            voiceInput.setText(configStore.getVoiceUrl() ?: "")
            tokenInput.setText(configStore.getVoiceToken() ?: "")
            cockpitInput.setText(configStore.getCockpitUrl() ?: "")
            cockpitTokenInput.setText(configStore.getCockpitToken() ?: "")
            shelfInput.setText(configStore.getShelfUrl() ?: "")
            locationInput.setText(SettingsForm.formatLocation(location))
            ownerInput.setText(owner ?: "")
            signalInput.setText(PresenceThresholds.format(thresholds))
        }
        // Nowhere to cancel back TO on first run -- there is no dashboard yet.
        cancelButton.visibility = if (hasConfig) View.VISIBLE else View.GONE
        connectButton.setOnClickListener { attemptSave() }
        cancelButton.setOnClickListener { onCancelled() }
        bluetoothAllow.setOnClickListener { requestBluetooth() }
        buildLookChips()
        if (publicBuild) {
            hideRowsForPublicBuild()
        } else {
            refreshPermissions()
            buildShelfRows()
            dir?.let { buildSceneRow(it); rescanImports(it) }
        }
        refreshLook()
        refreshBonded()
        // The views are reused across instances: always open at the top, chip and card rows at the start.
        scroll.post { scroll.scrollTo(0, 0); bondedScroll.scrollTo(0, 0); sceneScroll.scrollTo(0, 0) }
        scroll.scrollTo(0, 0); bondedScroll.scrollTo(0, 0); sceneScroll.scrollTo(0, 0)
    }

    /** Public build: everything in the settings column except the connections block (source chooser, servers box
     *  and its error) is GONE. That includes the look rows: the public build has one look, the Board, and its
     *  palette is fixed, so there is neither a look nor a theme to choose. Done by keeping a known set rather than listing the hidden
     *  rows, so a row added to the layout later is hidden here by default. */
    private fun hideRowsForPublicBuild() {
        val column = rootView.findViewById<LinearLayout>(R.id.setupColumn)
        val keep = HashSet<View>(publicKeep)
        for (i in 0 until column.childCount) {
            val v = column.getChildAt(i)
            if (v !in keep) v.visibility = View.GONE
        }
    }

    private fun chip(label: String, onClick: () -> Unit): TextView = TextView(ctx).apply {
        text = label
        textSize = 13f
        gravity = Gravity.CENTER
        minHeight = (44 * dp).toInt()
        setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), 0)
        setOnClickListener { onClick() }
    }

    private fun addChip(row: LinearLayout, c: TextView) {
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.marginEnd = (6 * dp).toInt()
        row.addView(c, lp)
    }

    private fun buildLookChips() {
        val pRow = rootView.findViewById<LinearLayout>(R.id.setupPresenterRow)
        val tRow = rootView.findViewById<LinearLayout>(R.id.setupThemeRow)
        pRow.removeAllViews(); tRow.removeAllViews()
        presenterChips.clear(); themeChips.clear()
        val names = mapOf(
            PresenterKind.CLASSIC to "Classic", PresenterKind.PATCHBAY to "Patchbay", PresenterKind.SCENE to "Scene",
            PresenterKind.BOARD to "Board",
        )
        for (k in offeredLooks(publicBuild)) {
            val label = names.getValue(k)
            val c = chip(label) {
                selectedPresenter = k
                refreshLook()
            }
            presenterChips[k] = c
            addChip(pRow, c)
        }
        for ((k, label) in listOf(ThemeKind.ORIGINAL to "Original", ThemeKind.BANTAM to "Bantam", ThemeKind.BLUEPRINT to "Blueprint", ThemeKind.DAYLIGHT to "Daylight")) {
            val c = chip(label) { selectedTheme = k; refreshLook() }
            themeChips[k] = c
            addChip(tRow, c)
        }
    }

    private fun buildSourceRow() {
        val parent = input.parent as LinearLayout
        val label = TextView(ctx).apply { text = "SOURCE"; textSize = 12f; setTextColor(ContextCompat.getColor(ctx, R.color.fg_dim)) }
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val sourceNames = mapOf(SourceKind.FLEET_STATE to "Fleet feed", SourceKind.LLAMA_CPP to "Local servers", SourceKind.DEMO to "Demo")
        for (k in offeredSources(publicBuild)) {
            val text = sourceNames.getValue(k)
            val c = chip(text) { selectedSource = k; refreshSource() }
            sourceChips[k] = c
            addChip(row, c)
        }
        val at = parent.indexOfChild(input)
        parent.addView(label, at)
        parent.addView(row, at + 1)
        parent.addView(sourceNote, at + 2)
        // after the (now shifted) fleet URL box and its error line
        val after = parent.indexOfChild(error) + 1
        parent.addView(llamaInput, after, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        parent.addView(llamaError, after + 1)
        parent.addView(allowControl, after + 2)
        parent.addView(allowControlHelp, after + 3)
        // The block above `input` is the CONNECTIONS header (the child just before the source label).
        publicKeep += listOf(parent.getChildAt(at - 1), label, row, sourceNote, llamaInput, llamaError, allowControl, allowControlHelp)
        refreshSource()
    }

    private fun refreshSource() {
        for ((k, c) in sourceChips) paintChip(c, k == selectedSource)
        val fleet = selectedSource == SourceKind.FLEET_STATE
        val llama = selectedSource == SourceKind.LLAMA_CPP
        input.visibility = if (fleet) View.VISIBLE else View.GONE
        error.visibility = if (fleet) View.INVISIBLE else View.GONE
        llamaInput.visibility = if (llama) View.VISIBLE else View.GONE
        if (!llama) llamaError.visibility = View.GONE
        allowControl.visibility = if (llama) View.VISIBLE else View.GONE
        allowControlHelp.visibility = if (llama) View.VISIBLE else View.GONE
        sourceNote.text = when (selectedSource) {
            SourceKind.FLEET_STATE -> ""
            SourceKind.LLAMA_CPP -> "Reads only, unless you allow loading below. llama.cpp, Ollama, llama-swap and LM Studio servers are recognised automatically; one address each, commas between them."
            SourceKind.DEMO -> "Bundled sample data, no network."
        }
        sourceNote.visibility = if (fleet) View.GONE else View.VISIBLE
    }

    private fun isScene(k: PresenterKind) = k == PresenterKind.SCENE

    private fun paintChip(c: TextView, on: Boolean) {
        c.setBackgroundColor(if (on) ctx.getColor(R.color.tone_normal_border) else Color.parseColor("#262A30"))
        c.setTextColor(if (on) ctx.getColor(R.color.bg) else ctx.getColor(R.color.fg_primary))
    }

    private fun refreshLook() {
        for ((k, c) in presenterChips) paintChip(c, k == selectedPresenter)
        for ((k, c) in themeChips) paintChip(c, k == selectedTheme)
        val scene = isScene(selectedPresenter)
        themeNote.visibility = if (scene) View.VISIBLE else View.GONE
        val showCards = scene && cards.isNotEmpty()
        sceneLabel.visibility = if (showCards) View.VISIBLE else View.GONE
        sceneScroll.visibility = if (showCards) View.VISIBLE else View.GONE
        importBox.visibility = if (scene && filesDir != null) View.VISIBLE else View.GONE
        shelfBox.visibility = if (scene && filesDir != null && !current.shelfUrl.isNullOrBlank()) View.VISIBLE else View.GONE
    }

    private fun rowGranted(row: PermissionRows.Row): Boolean =
        row.permissions.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

    /** Rebuild the PERMISSIONS rows from the live grant state. Grants are immediate and not part of SAVE/CANCEL. */
    fun refreshPermissions() {
        if (disposed || publicBuild) return
        permissionsBox.removeAllViews()
        val show = if (permissionRows.isEmpty()) View.GONE else View.VISIBLE
        permissionsLabel.visibility = show
        permissionsBox.visibility = show
        for (row in permissionRows) {
            val line = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val text = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            text.addView(TextView(ctx).apply { this.text = row.label; textSize = 14f; setTextColor(ContextCompat.getColor(ctx, R.color.fg_primary)) })
            text.addView(TextView(ctx).apply { this.text = row.purpose; textSize = 11f; setTextColor(ContextCompat.getColor(ctx, R.color.fg_dim)) })
            line.addView(text, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (rowGranted(row)) {
                line.addView(TextView(ctx).apply { setText(R.string.setup_perm_allowed); textSize = 13f; setTextColor(ContextCompat.getColor(ctx, R.color.fg_dim)) })
            } else {
                val forever = row.kind in permissionForever
                line.addView(Button(ctx).apply {
                    minHeight = (44 * dp).toInt()
                    setText(if (forever) R.string.setup_perm_open_settings else R.string.setup_perm_allow)
                    setOnClickListener { if (forever) openAppSettings() else requestPermissions(row.permissions.toTypedArray(), PermissionRows.requestCode(row.kind)) }
                })
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = (6 * dp).toInt()
            permissionsBox.addView(line, lp)
        }
    }

    private fun openAppSettings() {
        try {
            ctx.startActivity(
                android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", ctx.packageName, null))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (e: android.content.ActivityNotFoundException) {
            android.util.Log.w("Settings", "app settings unavailable: $e")
        }
    }

    /** A system answer for a row's request. Denied forever = still denied AND the system will not show a rationale,
     *  which only means something after we asked (before the first ask it is also false), hence [permissionAsked]. */
    fun onPermissionResult(kind: PermissionRows.Kind, permissions: Array<out String>, grantResults: IntArray) {
        if (disposed) return
        val row = permissionRows.firstOrNull { it.kind == kind } ?: return
        // An empty answer is a cancelled/interrupted request: nothing was decided.
        if (grantResults.isNotEmpty()) {
            val activity = ctx as? android.app.Activity
            val forever = !rowGranted(row) && activity != null && row.permissions.any {
                ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED &&
                    !androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(activity, it)
            }
            if (forever) permissionForever.add(kind) else permissionForever.remove(kind)
            android.util.Log.i("Settings", "permission row=$kind granted=${rowGranted(row)} forever_denied=$forever")
        }
        refreshPermissions()
        if (kind == PermissionRows.Kind.NEARBY) refreshBonded()
    }

    /** Rebuild the bonded-device chips. Called on open and again when the permission answer arrives. */
    fun refreshBonded() {
        if (publicBuild) return // no Bluetooth query at all in the public build
        bondedRow.removeAllViews()
        bondedScroll.visibility = View.GONE
        bondedNote.visibility = View.GONE
        bluetoothAllow.visibility = View.GONE
        val needsGrant = Build.VERSION.SDK_INT >= 31 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        if (needsGrant) { bluetoothAllow.visibility = View.VISIBLE; return }
        try {
            val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter == null || !adapter.isEnabled) {
                bondedNote.setText(R.string.setup_bluetooth_off); bondedNote.visibility = View.VISIBLE
                return
            }
            val devices = adapter.bondedDevices?.toList().orEmpty()
            if (devices.isEmpty()) {
                bondedNote.setText(R.string.setup_bluetooth_none); bondedNote.visibility = View.VISIBLE
                return
            }
            for (d in devices) {
                val addr = d.address
                val name = try { d.name } catch (e: SecurityException) { null }
                val c = chip((name ?: "?") + "\n" + addr) { ownerInput.setText(addr) }
                paintChip(c, false)
                addChip(bondedRow, c)
            }
            bondedScroll.visibility = View.VISIBLE
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT >= 31) bluetoothAllow.visibility = View.VISIBLE
        }
    }

    private fun buildSceneRow(dir: File) {
        val row = rootView.findViewById<LinearLayout>(R.id.setupSceneRow)
        // Reopening settings must not stack a second set of cards on the first.
        row.removeAllViews()
        cards.clear()
        val entries = SceneLocator.list(dir)
        if (entries.isEmpty()) return
        val tod = SceneRules.wantedTod(System.currentTimeMillis(), TimeZone.getDefault(), GeoPoint.load(dir))
        for (e in entries) {
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding((3 * dp).toInt(), (3 * dp).toInt(), (3 * dp).toInt(), (3 * dp).toInt())
                alpha = if (e.ok) 1f else 0.4f
            }
            val thumb = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(Color.parseColor("#262A30"))
            }
            card.addView(thumb, LinearLayout.LayoutParams((100 * dp).toInt(), (50 * dp).toInt()))
            val name = TextView(ctx).apply {
                text = if (e.`private`) e.title + "  " + ctx.getString(R.string.setup_scene_private) else e.title
                setTextColor(ctx.getColor(R.color.fg_primary))
                textSize = 11f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            card.addView(name, LinearLayout.LayoutParams((100 * dp).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
            if (!e.ok) {
                val why = TextView(ctx).apply {
                    text = e.error ?: ""
                    setTextColor(ctx.getColor(R.color.warn_hot))
                    textSize = 9f
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                card.addView(why, LinearLayout.LayoutParams((100 * dp).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
            } else {
                card.setOnClickListener { selectedScene = e.id; paintCards() }
                loadThumbnail(File(File(dir, SceneLocator.SCENES_DIR), e.id), tod, thumb)
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.marginEnd = (6 * dp).toInt()
            row.addView(card, lp)
            cards[e.id] = card
        }
        paintCards()
    }

    private fun importDir(): File? = ctx.getExternalFilesDir(null)?.let { File(it, "import") }

    private fun rescanImports(dir: File) {
        importCandidates = importDir()?.let { PackInstaller.scan(it, dir) }.orEmpty()
        buildImportRows()
    }

    private fun buildImportRows() {
        importBox.removeAllViews()
        if (importCandidates.isEmpty()) {
            importBox.addView(TextView(ctx).apply {
                text = ctx.getString(R.string.setup_import_hint, ctx.packageName)
                setTextColor(ctx.getColor(R.color.fg_dim))
                textSize = 11f
            })
            return
        }
        importBox.addView(TextView(ctx).apply {
            setText(R.string.setup_import_label)
            setTextColor(ctx.getColor(R.color.fg_dim))
            textSize = 12f
        })
        for (c in importCandidates) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
            }
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            fun line(t: String, color: Int, size: Float) = col.addView(TextView(ctx).apply {
                text = t; setTextColor(color); textSize = size
            })
            line(c.title ?: c.folder.name, ctx.getColor(R.color.fg_primary), 13f)
            if (c.error != null) {
                line(c.folder.name, ctx.getColor(R.color.fg_dim), 11f)
                line(c.error, ctx.getColor(R.color.warn_hot), 11f)
            } else {
                val state = ctx.getString(if (c.installed) R.string.setup_import_replaces else R.string.setup_import_new)
                line(c.id + "  " + ctx.getString(R.string.setup_import_detail, c.clips, PackInstaller.mb(c.bytes)) + "  " + state,
                    ctx.getColor(R.color.fg_dim), 11f)
            }
            importNotes[c.folder.name]?.let { (t, bad) ->
                line(t, ctx.getColor(if (bad) R.color.warn_hot else R.color.fg_primary), 11f)
            }
            row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (c.error == null) {
                val busy = c.folder.name in importing
                row.addView(Button(ctx).apply {
                    setText(R.string.setup_import_button)
                    minHeight = (44 * dp).toInt()
                    isEnabled = !busy
                    setOnClickListener { startImport(c) }
                })
            }
            importBox.addView(row)
        }
    }

    /** Copies on a background thread (about 40 MB on a slow flash). Never installs on its own and never touches
     *  the active choice. If the screen is closed meanwhile the copy still finishes; UI updates are skipped for
     *  a detached view. */
    private fun startImport(c: ImportCandidate) {
        val dir = filesDir ?: return
        val key = c.folder.name
        if (disposed) return
        if (!importRunning.compareAndSet(false, true)) {
            importNotes[key] = "Another import is running" to true
            buildImportRows()
            return
        }
        importing.add(key)
        importNotes[key] = "Importing 0/0" to false
        buildImportRows()
        val free = dir.usableSpace
        Thread {
            val result = try {
                PackInstaller.install(c.folder, dir, free) { done, total ->
                    mainHandler.post { if (!disposed && rootView.isAttachedToWindow) { importNotes[key] = "Importing $done/$total" to false; buildImportRows() } }
                }
            } catch (e: Exception) {
                InstallResult.Refused(e.message ?: "unexpected error")
            } finally {
                importRunning.set(false)
            }
            mainHandler.post {
                if (disposed) return@post
                importing.remove(key)
                importNotes[key] = when (result) {
                    is InstallResult.Ok -> "Imported ${result.id}" to false
                    is InstallResult.Refused -> "Not imported: ${result.reason}" to true
                }
                if (rootView.isAttachedToWindow) {
                    buildSceneRow(dir)
                    rescanImports(dir)
                    refreshLook()
                }
            }
        }.start()
    }


    private fun buildShelfRows() {
        shelfBox.removeAllViews()
        val url = current.shelfUrl
        if (url.isNullOrBlank() || filesDir == null) return
        shelfBox.addView(TextView(ctx).apply {
            setText(R.string.setup_shelf_section)
            setTextColor(ctx.getColor(R.color.fg_dim))
            textSize = 12f
        })
        shelfBox.addView(Button(ctx).apply {
            setText(R.string.setup_shelf_get_list)
            minHeight = (44 * dp).toInt()
            isEnabled = !shelfFetching && shelfDownloading == null
            setOnClickListener { startShelfFetch(url) }
        })
        shelfLine?.let { (t, bad) ->
            shelfBox.addView(TextView(ctx).apply {
                text = t; setTextColor(ctx.getColor(if (bad) R.color.warn_hot else R.color.fg_primary)); textSize = 11f
            })
        }
        for (sk in shelfSkipped) {
            shelfBox.addView(TextView(ctx).apply {
                text = (sk.id ?: "?") + ": " + sk.reason
                setTextColor(ctx.getColor(R.color.warn_hot)); textSize = 11f
            })
        }
        for (p in shelfPacks) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
            }
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            fun line(t: String, color: Int, size: Float) = col.addView(TextView(ctx).apply {
                text = t; setTextColor(color); textSize = size
            })
            line(p.title, ctx.getColor(R.color.fg_primary), 13f)
            val state = when (shelfStates[p.id]) {
                ShelfState.SAME -> R.string.setup_shelf_same
                ShelfState.REPLACES -> R.string.setup_import_replaces
                else -> R.string.setup_import_new
            }
            line(p.id + "  " + ctx.getString(R.string.setup_import_detail, p.clips, PackInstaller.mb(p.bytes)) +
                (if (p.private) "  " + ctx.getString(R.string.setup_shelf_private) else "") + "  " + ctx.getString(state),
                ctx.getColor(R.color.fg_dim), 11f)
            shelfNotes[p.id]?.let { (t, bad) -> line(t, ctx.getColor(if (bad) R.color.warn_hot else R.color.fg_primary), 11f) }
            row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Button(ctx).apply {
                setText(R.string.setup_shelf_download)
                minHeight = (44 * dp).toInt()
                isEnabled = shelfDownloading == null && !shelfFetching
                setOnClickListener { startShelfDownload(url, p) }
            })
            shelfBox.addView(row)
        }
    }

    /** Fetches the index on a background thread. Downloads nothing. */
    private fun startShelfFetch(url: String) {
        val dir = filesDir ?: return
        if (disposed || shelfFetching) return
        shelfFetching = true
        shelfLine = "Fetching the list" to false
        buildShelfRows()
        Thread {
            val r = try { ShelfDownloader.fetchIndex(url) } catch (e: Exception) { ShelfParse.Err(e.message ?: "unexpected error") }
            val states = if (r is ShelfParse.Ok) r.packs.associate { it.id to ShelfDownloader.state(dir, it) } else emptyMap()
            mainHandler.post {
                if (disposed) return@post
                shelfFetching = false
                when (r) {
                    is ShelfParse.Err -> { shelfLine = "Shelf unreachable: ${r.reason}" to true; shelfPacks = emptyList(); shelfSkipped = emptyList() }
                    is ShelfParse.Ok -> {
                        shelfLine = if (r.packs.isEmpty() && r.skipped.isEmpty()) "The shelf is empty" to false else null
                        shelfPacks = r.packs; shelfSkipped = r.skipped; shelfStates = states
                    }
                }
                shelfNotes.clear()
                buildShelfRows()
            }
        }.start()
    }

    /** Same lock as the folder import: one install at a time. Never activates the pack. */
    private fun startShelfDownload(url: String, p: ShelfPack) {
        val dir = filesDir ?: return
        if (disposed) return
        if (!importRunning.compareAndSet(false, true)) {
            shelfNotes[p.id] = "Another import is running" to true
            buildShelfRows()
            return
        }
        shelfDownloading = p.id
        shelfNotes[p.id] = "Downloading 0/${p.files.size}" to false
        buildShelfRows()
        val cache = ctx.cacheDir
        val listed = shelfPacks
        Thread {
            var states: Map<String, ShelfState> = emptyMap()
            val result = try {
                ShelfDownloader.download(url, p, dir, cache) { phase, done, total ->
                    val word = if (phase == ShelfPhase.DOWNLOADING) "Downloading" else "Installing"
                    mainHandler.post { if (!disposed && rootView.isAttachedToWindow) { shelfNotes[p.id] = "$word $done/$total" to false; buildShelfRows() } }
                }
            } catch (e: Exception) {
                InstallResult.Refused(e.message ?: "unexpected error")
            } finally {
                importRunning.set(false)
            }
            if (result is InstallResult.Ok) states = listed.associate { it.id to ShelfDownloader.state(dir, it) }
            mainHandler.post {
                if (disposed) return@post
                shelfDownloading = null
                shelfNotes[p.id] = when (result) {
                    is InstallResult.Ok -> "Installed ${result.id}" to false
                    is InstallResult.Refused -> "Not installed: ${result.reason}" to true
                }
                if (result is InstallResult.Ok) shelfStates = states
                if (rootView.isAttachedToWindow) {
                    if (result is InstallResult.Ok) { buildSceneRow(dir); rescanImports(dir); refreshLook() }
                    buildShelfRows()
                }
            }
        }.start()
    }

    private fun paintCards() {
        for ((id, card) in cards) {
            card.setBackgroundColor(if (id == selectedScene) ctx.getColor(R.color.tone_normal_border) else Color.TRANSPARENT)
        }
    }

    /** One frame of the pack's calm loop for [tod], decoded off the main thread; a missing or undecodable
     *  clip leaves the plain placeholder (the card keeps its title). */
    private fun loadThumbnail(packDir: File, tod: Tod, into: ImageView) {
        Thread {
            val bmp: Bitmap? = try {
                val pack = ((ScenePack.parse(File(packDir, SceneLocator.PACK_FILE).readText())) as? PackParse.Ok)?.pack
                val clip = pack?.let { File(packDir, it.loopName(tod, Weather.CALM)) }
                if (clip == null || !clip.isFile) null else {
                    val r = MediaMetadataRetriever()
                    try {
                        r.setDataSource(clip.absolutePath)
                        r.getFrameAtTime(0)?.let { Bitmap.createScaledBitmap(it, 160, 80, true) }
                    } finally { r.release() }
                }
            } catch (t: Throwable) { null }
            if (bmp != null) into.post { into.setImageBitmap(bmp) }
        }.start()
    }


    private fun attemptSave() {
        // Public build: the hidden rows are not read at all.
        fun box(e: EditText) = if (publicBuild) "" else e.text.toString()
        val form = SettingsInput(
            baseUrl = box(input), voiceUrl = box(voiceInput), voiceToken = box(tokenInput),
            cockpitUrl = box(cockpitInput), cockpitToken = box(cockpitTokenInput),
            shelfUrl = box(shelfInput),
            location = box(locationInput), ownerPhone = box(ownerInput), phoneSignal = box(signalInput),
            presenter = selectedPresenter, theme = selectedTheme,
            sourceKind = selectedSource, llamaEndpoints = llamaInput.text.toString(),
            allowModelControl = allowControl.isChecked,
            // A card choice only counts while the scene cards are showing.
            scene = if (isScene(selectedPresenter)) selectedScene else initialScene,
        )
        for ((f, v) in errorViews) {
            if (publicBuild && f != SettingsField.LLAMA_ENDPOINTS) continue // hidden rows keep their GONE
            // The original three keep their reserved line (INVISIBLE); the new ones collapse.
            v.second.visibility = if ((f == SettingsField.BASE_URL && selectedSource == SourceKind.FLEET_STATE) || f == SettingsField.VOICE_URL) View.INVISIBLE else View.GONE
        }
        when (val r = SettingsForm.evaluate(form, current, publicBuild)) {
            is SettingsResult.Invalid -> {
                for (f in r.fields) {
                    val (_, tv) = errorViews.getValue(f)
                    tv.text = r.details[f] ?: ctx.getString(errorText.getValue(f))
                    tv.visibility = View.VISIBLE
                }
                status.setText(R.string.setup_fix_field)
                status.visibility = View.VISIBLE
                val first = errorViews.getValue(r.fields.first()).first
                scroll.post {
                    val rect = Rect(0, 0, first.width, first.height)
                    scroll.offsetDescendantRectToMyCoords(first, rect)
                    scroll.smoothScrollTo(0, maxOf(0, rect.top - (8 * dp).toInt()))
                }
            }
            is SettingsResult.Ok -> {
                status.visibility = View.GONE
                onSaved(r.plan)
            }
        }
    }
}
