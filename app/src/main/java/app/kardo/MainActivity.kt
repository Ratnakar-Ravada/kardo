package app.kardo

import android.app.Dialog
import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.ActivityNotFoundException
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.net.Uri
import android.provider.Settings
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.text.Editable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import app.kardo.scan.ScanActivity
import app.kardo.catalog.CardCatalog
import app.kardo.catalog.CardSuggestions
import app.kardo.catalog.CardQuery
import app.kardo.ui.*
import app.kardo.vault.CardRecord
import app.kardo.vault.CardValidation
import app.kardo.vault.VaultData
import app.kardo.vault.VaultSession
import app.kardo.vault.VaultStore
import app.kardo.widget.KardoWidget
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.UUID
import javax.crypto.Cipher

private data class ScannedCard(
    val number: String,
    val expiry: String,
    val suggestions: CardSuggestions,
    val name: String,
    val cvv: String,
    val securityGrid: Map<String, String>,
) {
    override fun toString() = "ScannedCard(redacted)"
}

private const val CLIPBOARD_MARKER = "app.kardo.CLIPBOARD_MARKER"

class MainActivity : WalletActivity()
class QuickCopyActivity : WalletActivity()

/** All entry points pass through the same locked state and authentication flow. */
open class WalletActivity : AppCompatActivity() {
    private lateinit var store: VaultStore
    private lateinit var root: FrameLayout
    private var session: VaultSession? = null
    private var prompt: BiometricPrompt? = null
    private var activeDialog: Dialog? = null
    private val dialogs = linkedSetOf<Dialog>()
    private var browser: CardBrowserView? = null
    private var favoritePanel: View? = null
    private var cardMenu: PopupMenu? = null
    private var busy = false
    private var operationId = 0L
    private var settingsVisible = false
    private var pendingExport: ByteArray? = null
    private var clipboardExpiry: Runnable? = null
    private val quick get() = this is QuickCopyActivity

    private val scanner = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val scanned = result.data?.takeUnless { it.getBooleanExtra(ScanActivity.EXTRA_MANUAL, false) }?.let {
                ScannedCard(
                    it.getStringExtra(ScanActivity.EXTRA_NUMBER).orEmpty(),
                    it.getStringExtra(ScanActivity.EXTRA_EXPIRY).orEmpty(),
                    CardSuggestions(
                        bank = it.getStringExtra(ScanActivity.EXTRA_BANK).orEmpty(),
                        product = it.getStringExtra(ScanActivity.EXTRA_PRODUCT).orEmpty(),
                        cardType = it.getStringExtra(ScanActivity.EXTRA_TYPE).orEmpty(),
                        network = it.getStringExtra(ScanActivity.EXTRA_NETWORK).orEmpty(),
                        tier = it.getStringExtra(ScanActivity.EXTRA_TIER).orEmpty(),
                    ),
                    name = it.getStringExtra(ScanActivity.EXTRA_NAME).orEmpty(),
                    cvv = it.getStringExtra(ScanActivity.EXTRA_CVV).orEmpty(),
                    securityGrid = it.getBundleExtra(ScanActivity.EXTRA_SECURITY_GRID)?.let { grid ->
                        ('A'..'Z').mapNotNull { letter ->
                            val key = letter.toString()
                            grid.getString(key)?.takeIf { value -> value.length in 1..4 && value.all { digit -> digit in '0'..'9' } }
                                ?.let { value -> key to value }
                        }.toMap()
                    }.orEmpty(),
                )
            }
            unlock {
                showWallet()
                openEditor(scanned = scanned)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Sensitive fields and navigation state are deliberately never restored by Android.
        super.onCreate(null)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.setHideOverlayWindows(true)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        root = FrameLayout(this).apply {
            background = if (quick) shape(Palette.background, 26) else android.graphics.drawable.ColorDrawable(Palette.background)
            clipToOutline = quick
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            isSaveEnabled = false
            isSaveFromParentEnabled = false
        }
        setContentView(root)
        if (quick) {
            val metrics = resources.displayMetrics
            window.setLayout((metrics.widthPixels * .94f).toInt(), (metrics.heightPixels * .86f).toInt())
            window.setGravity(Gravity.CENTER)
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            favoritePanel?.visibility = if (insets.isVisible(WindowInsetsCompat.Type.ime())) View.GONE else View.VISIBLE
            insets
        }
        store = VaultStore(this)
        KardoWidget.refresh(this)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    settingsVisible && session != null -> showWallet()
                    session != null -> lock()
                    else -> finish()
                }
            }
        })
        showLocked()
        if (quick && store.exists()) root.post { unlock(::afterQuickUnlock) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (quick) {
            closeWallet()
            showLocked(animate = false)
            root.post { if (store.exists()) unlock(::afterQuickUnlock) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Restart at the lock screen without retaining pending card or picker results.
        outState.clear()
    }

    override fun onStop() {
        closeWallet()
        showLocked(animate = false)
        super.onStop()
    }

    override fun onDestroy() {
        closeWallet()
        clipboardExpiry?.let(root::removeCallbacks)
        clipboardExpiry = null
        pendingExport?.fill(0)
        pendingExport = null
        super.onDestroy()
    }

    private fun showLocked(animate: Boolean = true) {
        settingsVisible = false
        val hasVault = store.exists()
        val screen = column().apply { pad(26, 16) }
        screen.addView(brand())
        val content = column().apply {
            gravity = Gravity.CENTER_VERTICAL
            addSpace(28)
        }
        content.addView(label(if (hasVault) "Everything you need.\nOnly yours to open." else "Your cards.\nA little closer.", 34f, bold = true))
        content.addSpace(14)
        content.addView(offlineAssurance())
        content.addSpace(24)
        val sample = CardArtView(this).apply {
            bind(null)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        content.addView(sample, LinearLayout.LayoutParams(-1, dp(170)))
        content.addSpace(24)
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            defaultFocusHighlightEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(content)
        }
        screen.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        screen.addSpace(16)
        screen.addView(actionButton(if (hasVault) "Unlock wallet" else "Create my wallet", "lock") {
            if (store.exists()) unlock { if (quick) afterQuickUnlock() else showWallet() }
            else createVault()
        }, LinearLayout.LayoutParams(-1, dp(58)))
        screen.addSpace(10)
        screen.addView(actionButton("Restore encrypted backup", primary = false) { chooseImport() }, LinearLayout.LayoutParams(-1, dp(48)))
        screen.addSpace(16)
        screen.addView(label("ON THIS DEVICE  ·  ALWAYS OFFLINE", 10f, Palette.muted).apply {
            gravity = Gravity.CENTER
            letterSpacing = .16f
        }, LinearLayout.LayoutParams(-1, -2))
        screen.addView(actionButton("Privacy policy", primary = false, action = ::showPrivacyPolicy).apply {
            backgroundTintList = ColorStateList.valueOf(android.graphics.Color.TRANSPARENT)
            setTextColor(Palette.muted)
        }, LinearLayout.LayoutParams(-1, dp(48)))
        screen.addSpace(8)
        replace(screen, animate)
    }

    private fun brand(compact: Boolean = false): View = row().apply {
        addView(label("kardo", if (compact) 24f else 28f, bold = true).apply {
            letterSpacing = -.04f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (!compact) addView(label("●  Offline", 12f, Palette.teal).apply {
            pad(12, 8)
            background = shape(Palette.surface, 16)
        })
    }

    private fun offlineAssurance(): View = column().apply {
        pad(16)
        background = shape(Palette.surface, 20, true)
        addView(row().apply {
            addView(Glyph(this@WalletActivity, "shield"), LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) })
            addView(label(getString(R.string.offline_assurance_title), 18f, Palette.teal, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        })
        addSpace(8)
        addView(label(getString(R.string.offline_assurance_body), 14f, Palette.muted))
        addSpace(8)
        addView(label(getString(R.string.offline_assurance_network), 12f, Palette.text))
        addSpace(10)
        addView(actionButton(getString(R.string.offline_assurance_settings), "settings", false, ::openAndroidAppSettings), LinearLayout.LayoutParams(-1, dp(48)))
        addSpace(6)
        addView(label(getString(R.string.offline_assurance_sharing), 11f, Palette.muted))
    }

    private fun openAndroidAppSettings() {
        // Android has no public API for an ordinary app to revoke its own normal INTERNET
        // permission. Kardo never requests it. Use the supported, package-scoped settings
        // screen rather than undocumented manufacturer-specific network controls.
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } catch (_: ActivityNotFoundException) {
            notice("Android app settings aren’t available on this device. Kardo still has no internet permission.")
        } catch (_: SecurityException) {
            notice("This device restricts access to app settings. Kardo still has no internet permission.")
        }
    }

    private fun showWallet() {
        val data = currentData() ?: return
        settingsVisible = false
        browser?.clear()
        favoritePanel?.let(::clearSecurityGridViews)
        val dense = useDenseWalletLayout()
        val favorite = data.cards.find { it.id == data.favoriteId } ?: data.cards.firstOrNull()
        val showFeatured = !dense && usableWindowHeightDp() >= 720
        val shell = column().apply { pad(if (dense) 16 else 22, if (dense) 8 else 12) }
        val top = row()
        top.addView(brand(dense), LinearLayout.LayoutParams(0, -2, 1f))
        if (dense) top.addView(iconButton("settings", getString(R.string.wallet_details_settings), ::showSettings),
            LinearLayout.LayoutParams(dp(48), dp(48)))
        if (!showFeatured && favorite != null) {
            val favoriteId = favorite.id
            top.addView(iconButton("star", getString(R.string.wallet_details_open_favorite)) { openDetails(favoriteId) },
                LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        top.addView(iconButton("lock", "Lock wallet", ::lock), LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(12) })
        shell.addView(top)
        shell.addSpace(12)
        favoritePanel = favorite?.takeIf { showFeatured }?.let { card ->
            val cardId = card.id
            column().apply {
                val featured = CardDetailsView(
                    this@WalletActivity, card, favorite = data.favoriteId == card.id, compact = true,
                    onCopy = { key -> copyCardDetail(cardId, key) },
                    onOpen = { openDetails(cardId) },
                )
                val height = (resources.configuration.screenHeightDp * .30f).toInt().coerceIn(236, 280)
                addView(featured, LinearLayout.LayoutParams(-1, dp(height)))
                addSpace(14)
            }.also { shell.addView(it) }
        }
        val cards = createBrowser(data, compact = false)
        browser = cards
        shell.addView(cards, LinearLayout.LayoutParams(-1, 0, 1f))
        shell.addSpace(10)
        val buttons = row()
        buttons.addView(actionButton(if (dense) getString(R.string.wallet_details_scan_short) else "Scan card", "scan", false) { startScan() },
            LinearLayout.LayoutParams(0, dp(if (dense) 56 else 52), 1f))
        buttons.addView(actionButton(if (dense) getString(R.string.wallet_details_add_short) else "Add card", "plus") { chooseCardSource() },
            LinearLayout.LayoutParams(0, dp(if (dense) 56 else 52), 1f).apply { marginStart = dp(12) })
        shell.addView(buttons)
        if (!dense) {
            shell.addSpace(12)
            shell.addView(navigation(false))
        }
        replace(shell)
    }

    private fun usableWindowHeightDp(): Int {
        val metrics = windowManager.currentWindowMetrics
        val bars = metrics.windowInsets.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars())
        return ((metrics.bounds.height() - bars.top - bars.bottom) / resources.displayMetrics.density).toInt()
    }

    private fun useDenseWalletLayout(): Boolean = usableWindowHeightDp() < 560 || resources.configuration.fontScale >= 1.4f

    private fun createBrowser(data: VaultData, compact: Boolean): CardBrowserView = CardBrowserView(
        this, data, compact,
        onOpen = ::openDetails,
        onCopy = { id, key -> copyField(id, CardShareSheet.label(key)) { CardShareSheet.value(it, key) } },
        onShare = ::openShare,
        dense = !compact && useDenseWalletLayout(),
    )

    private fun showSearch() {
        val data = currentData() ?: return
        browser?.clear()
        favoritePanel?.let(::clearSecurityGridViews)
        favoritePanel = null
        val shell = column().apply { pad(18, 14) }
        val heading = row()
        heading.addView(label("Search your cards", 23f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        heading.addView(iconButton("lock", "Close search and lock", ::lock), LinearLayout.LayoutParams(dp(48), dp(48)))
        shell.addView(heading)
        shell.addSpace(8)
        shell.addView(label("Search, then choose from the top three matches.", 12f, Palette.muted))
        shell.addSpace(14)
        val cards = createBrowser(data, compact = true)
        browser = cards
        shell.addView(cards, LinearLayout.LayoutParams(-1, 0, 1f))
        replace(shell)
        cards.requestSearchFocus()
    }

    private fun openShare(id: String) {
        if (cardById(id) == null) return
        freshUnlock("Choose details to share") { showShareOptions(id) }
    }

    private fun showShareOptions(id: String) {
        val card = cardById(id) ?: return
        dismissDialogs()
        val dialog = CardShareSheet.show(this, card) { selected ->
            freshUnlock("Share card details") {
                val current = cardById(id) ?: return@freshUnlock
                val text = CardShareSheet.text(current, selected)
                if (text.isBlank()) {
                    notice("Select at least one field to share")
                    return@freshUnlock
                }
                dismissDialogs()
                haptic(HapticFeedbackConstants.CONFIRM)
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }, "Share selected card details"))
            }
        }
        secureDialog(dialog)
    }

    private fun copyCardDetail(id: String, key: String) {
        val title = CardShareSheet.label(key).takeIf(String::isNotBlank) ?: return
        copyField(id, title, dismissAfterCopy = false) { CardShareSheet.value(it, key) }
    }

    private fun openDetails(id: String) {
        val card = cardById(id) ?: return
        dismissDialogs()
        val bounds = windowManager.currentWindowMetrics.bounds
        val narrowCard = minOf(bounds.width() - dp(24), dp(560)) < dp(380)
        val stackedActions = (resources.configuration.fontScale >= 1.4f && narrowCard) ||
            bounds.width() / resources.displayMetrics.density < 330
        val body = column().apply {
            pad(16)
            background = shape(Palette.background, 26)
            isSaveEnabled = false
            isSaveFromParentEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        }
        lateinit var details: CardDetailsView
        val header = row()
        header.addView(column().apply {
            addView(label(cardTitle(card), 21f, bold = true).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            addSpace(5)
            addView(label(getString(if (stackedActions) R.string.wallet_details_short_identity else R.string.wallet_details_identity,
                card.number.takeLast(4)), 12f, Palette.muted))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val more = iconButton("more", getString(R.string.wallet_details_options)) { }
        more.setOnClickListener { details.hide(); showCardOptions(id, more) }
        header.addView(more, LinearLayout.LayoutParams(dp(48), dp(48)))
        lateinit var dialog: Dialog
        header.addView(iconButton("close", getString(R.string.wallet_details_close)) { dialog.dismiss() },
            LinearLayout.LayoutParams(dp(48), dp(48)))
        body.addView(header)
        body.addSpace(12)
        var revealButton: MaterialButton? = null
        details = CardDetailsView(
            this, card, favorite = currentData()?.favoriteId == id,
            onCopy = { key ->
                details.hide()
                copyCardDetail(id, key)
            },
            onRevealChanged = { visible ->
                val title = getString(if (visible) R.string.wallet_details_hide else R.string.wallet_details_reveal)
                revealButton?.apply { text = title; contentDescription = title }
            },
        )
        body.addView(details, LinearLayout.LayoutParams(-1, 0, 1f))
        body.addSpace(12)
        val actions = (if (stackedActions) column() else row()).apply { tag = "card-details-actions" }
        revealButton = actionButton(getString(R.string.wallet_details_reveal), "eye", false) {
            if (details.isRevealed) details.hide()
            else freshUnlock(getString(R.string.wallet_details_reveal_prompt)) {
                if (!details.isAttachedToWindow) return@freshUnlock
                val current = cardById(id) ?: return@freshUnlock
                details.reveal(current)
            }
        }
        actions.addView(revealButton, if (stackedActions) LinearLayout.LayoutParams(-1, dp(56))
            else LinearLayout.LayoutParams(0, dp(52), 1f))
        actions.addView(actionButton(getString(R.string.wallet_details_share), "share") {
            details.hide()
            openShare(id)
        }, (if (stackedActions) LinearLayout.LayoutParams(-1, dp(56))
            else LinearLayout.LayoutParams(0, dp(52), 1f)).apply {
                if (stackedActions) topMargin = dp(8) else marginStart = dp(10)
            })
        body.addView(actions)
        dialog = CardDetailsDialog(this, body)
        dialog.setOnDismissListener {
            cardMenu?.dismiss()
            clearCardDialogViews(body)
        }
        secureDialog(dialog)
    }

    private fun showCardOptions(id: String, anchor: View) {
        if (!anchor.isAttachedToWindow || cardById(id) == null) return
        cardMenu?.dismiss()
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, R.string.wallet_details_edit)
        val isFavorite = currentData()?.favoriteId == id
        menu.menu.add(0, 2, 1, if (isFavorite) R.string.wallet_details_is_favorite else R.string.wallet_details_favorite)
            .isEnabled = !isFavorite
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> freshUnlock(getString(R.string.wallet_details_edit)) {
                    val current = cardById(id) ?: return@freshUnlock
                    openEditor(current)
                }
                2 -> currentData()?.let { data ->
                    saveData(data.copy(favoriteId = id)) {
                        dismissDialogs()
                        showWallet()
                        notice(getString(R.string.wallet_details_favorite_updated))
                    }
                }
                else -> return@setOnMenuItemClickListener false
            }
            true
        }
        menu.setOnDismissListener { if (cardMenu === menu) cardMenu = null }
        cardMenu = menu
        menu.show()
    }

    private fun clearCardDialogViews(view: View) {
        view.animate().cancel()
        view.setOnClickListener(null)
        view.isClickable = false
        view.isEnabled = false
        view.contentDescription = null
        when (view) {
            is CardDetailsView -> view.clear()
            is TextView -> view.text = ""
            is ViewGroup -> for (index in 0 until view.childCount) clearCardDialogViews(view.getChildAt(index))
        }
    }

    private fun openEditor(existing: CardRecord? = null, scanned: ScannedCard? = null) {
        if (session == null) return
        val body = column().apply { pad(4, 6) }
        body.addView(label("Just the essentials. Add the rest when you need it.", 14f, Palette.muted))
        body.addSpace(18)
        val number = input("Card number", scanned?.number?.ifBlank { null } ?: existing?.number.orEmpty(), InputType.TYPE_CLASS_NUMBER, 23)
        val expiry = input("Expiry · optional", scanned?.expiry?.ifBlank { null } ?: existing?.expiry.orEmpty(), InputType.TYPE_CLASS_DATETIME, 5)
        val cvv = input("CVV · optional", scanned?.cvv?.ifBlank { null } ?: existing?.cvv.orEmpty(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD, 4)
        expiry.editText!!.addTextChangedListener(object : TextWatcher {
            private var editing = false
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (editing) return
                val digits = s.toString().filter(Char::isDigit).take(4)
                val formatted = if (digits.length > 2) digits.take(2) + "/" + digits.drop(2) else digits
                if (formatted != s.toString()) {
                    editing = true
                    expiry.editText!!.setText(formatted)
                    expiry.editText!!.setSelection(formatted.length)
                    editing = false
                }
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        body.addView(number)
        body.addSpace(12)
        val pair = row()
        pair.addView(expiry, LinearLayout.LayoutParams(0, -2, 1f))
        pair.addView(cvv, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        body.addView(pair)
        body.addSpace(12)
        val optional = column().apply { visibility = if (existing == null && scanned?.name.isNullOrBlank()) View.GONE else View.VISIBLE }
        val holder = input("Name on card · optional", scanned?.name?.ifBlank { null } ?: existing?.holder.orEmpty(), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
        val nickname = input("Nickname · optional", existing?.label.orEmpty())
        val owner = input("Belongs to · optional", existing?.owner.orEmpty(), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        optional.addView(holder)
        optional.addSpace(12)
        optional.addView(nickname)
        optional.addSpace(12)
        optional.addView(owner)
        val more = actionButton(if (existing == null) "+  Add name or nickname" else "Name and nickname", primary = false) { optional.visibility = if (optional.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        body.addView(more, LinearLayout.LayoutParams(-1, dp(44)))
        body.addView(optional)
        val detected = scanned?.suggestions ?: CardCatalog.detect(number.editText!!.text.toString())
        val metadata = CardMetadataEditor(this, currentData() ?: return, existing, detected)
        body.addView(metadata)
        body.addSpace(12)
        val securityGrid = SecurityGridEditor(this, scanned?.securityGrid ?: existing?.securityGrid.orEmpty())
        body.addView(securityGrid)
        number.editText!!.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { metadata.suggest(s.toString()) }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        body.addSpace(16)
        val save = actionButton(if (existing == null) "Save card" else "Save changes", "check") {
            val digits = CardValidation.normalizeNumber(number.editText!!.text.toString())
            val date = expiry.editText!!.text.toString().trim()
            val securityCode = cvv.editText!!.text.toString().trim()
            number.error = if (CardValidation.isValidNumber(digits)) null else "Check the card number"
            expiry.error = if (date.isBlank() || CardValidation.isValidExpiry(date)) null else "Use MM/YY"
            cvv.error = if (CardValidation.isValidCvv(securityCode)) null else "Use 3 or 4 digits"
            if (number.error != null || expiry.error != null || cvv.error != null) return@actionButton
            val data = currentData() ?: return@actionButton
            val record = metadata.applyTo(CardRecord(
                id = existing?.id ?: UUID.randomUUID().toString(), number = digits,
                expiry = date, holder = holder.editText!!.text.toString().trim(),
                label = nickname.editText!!.text.toString().trim(), owner = owner.editText!!.text.toString().trim(),
                color = existing?.color ?: data.cards.size % 3, cvv = securityCode,
                securityGrid = securityGrid.values(),
            ))
            val cards = if (existing == null) data.cards + record else data.cards.map { if (it.id == record.id) record else it }
            val commit = commit@{
                val updated = try {
                    metadata.saveOptions(data).copy(cards = cards, favoriteId = data.favoriteId ?: record.id)
                } catch (_: IllegalArgumentException) {
                    notice("Couldn’t add this option. Check its name and try again.")
                    return@commit
                }
                saveData(updated) {
                    haptic(HapticFeedbackConstants.CONFIRM)
                    dismissDialogs()
                    showWallet()
                    notice("Card saved")
                }
            }
            val custom = metadata.customEntries()
            if (custom.isEmpty()) commit()
            else secureDialog(MaterialAlertDialogBuilder(this)
                .setTitle("Add reusable options?")
                .setMessage(custom.entries.joinToString("\n") { (field, value) -> "${field.displayLabel} · $value" })
                .setNegativeButton("Keep editing", null)
                .setPositiveButton("Add and save") { _, _ -> commit() }
                .create())
        }
        body.addView(save, LinearLayout.LayoutParams(-1, dp(54)))
        if (existing != null) body.addView(actionButton("Delete card", primary = false) { confirmDelete(existing) }.apply { setTextColor(Palette.danger) })
        showDialog(if (existing == null) "Add a card" else "Edit card", body)
    }

    private fun confirmDelete(card: CardRecord) {
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Delete this card?")
            .setMessage("${cardTitle(card)} ending ${card.number.takeLast(4)} will be removed from this phone. Existing exports keep their own copy.")
            .setNegativeButton("Keep card", null)
            .setPositiveButton("Delete") { _, _ ->
                val data = currentData() ?: return@setPositiveButton
                val remaining = data.cards.filterNot { it.id == card.id }
                saveData(data.copy(cards = remaining, favoriteId = if (data.favoriteId == card.id) remaining.firstOrNull()?.id else data.favoriteId)) {
                    showWallet(); notice("Card deleted")
                }
            }.create()
        activeDialog?.dismiss()
        secureDialog(dialog)
    }

    private fun showSettings() {
        if (session == null) return
        settingsVisible = true
        val shell = column().apply { pad(22, 16) }
        shell.addView(brand())
        val content = column()
        content.addSpace(36)
        content.addView(label("Yours.\nBy design.", 36f, bold = true))
        content.addSpace(14)
        content.addView(offlineAssurance())
        content.addSpace(30)
        fun item(title: String, subtitle: String, icon: String, action: () -> Unit) {
            val line = row().apply { pad(18); ripple() }
            line.addView(Glyph(this, icon), LinearLayout.LayoutParams(dp(26), dp(26)))
            line.addView(column().apply {
                addView(label(title, 16f, bold = true))
                addSpace(7)
                addView(label(subtitle, 12f, Palette.muted))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(16) })
            line.addView(Glyph(this, "chevron", Palette.muted), LinearLayout.LayoutParams(dp(20), dp(20)))
            line.setOnClickListener { action() }
            content.addView(line)
            content.addSpace(12)
        }
        item("Search widget", "A compact, authenticated card search", "search", ::pinWidget)
        item("Export encrypted backup", "Keep a local copy and a separate recovery key", "shield") { freshUnlock("Export your wallet", ::beginExport) }
        item("Restore a backup", "Replace this wallet from an encrypted export", "back", ::chooseImport)
        item("Privacy policy", "How local data, copying and sharing work", "shield", ::showPrivacyPolicy)
        item("Lock wallet", "Require authentication again", "lock", ::lock)
        content.addSpace(14)
        content.addView(label("Kardo tries to clear its clipboard entry after 45 seconds with the app in focus. The clipboard or keyboard history may keep a copy.", 13f, Palette.muted))
        content.addSpace(14)
        content.addView(label("Recovery matters", 15f, bold = true))
        content.addSpace(8)
        content.addView(label("Keep an encrypted export and its recovery key separately. Losing this phone or resetting its screen lock can make the local wallet inaccessible.", 13f, Palette.muted))
        content.addSpace(24)
        content.addView(label("Kardo  ${BuildConfig.VERSION_NAME}\nLocal storage · On-device scanning", 11f, Palette.muted))
        val scroll = ScrollView(this).apply { addView(content); overScrollMode = View.OVER_SCROLL_NEVER }
        shell.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        shell.addSpace(16)
        shell.addView(navigation(true))
        replace(shell)
    }

    private fun showPrivacyPolicy() {
        val text = assets.open("privacy-policy.txt").bufferedReader().use { it.readText() }
        val body = column().apply {
            addView(label(text, 14f, Palette.muted).apply { setLineSpacing(dp(4).toFloat(), 1f) })
        }
        showDialog("Privacy policy", body)
    }

    private fun navigation(settings: Boolean): View = row().apply {
        background = shape(Palette.surface, 22)
        addView(actionButton("Wallet", "card", false) { showWallet() }.apply { setTextColor(if (!settings) Palette.teal else Palette.muted) }, LinearLayout.LayoutParams(0, dp(54), 1f))
        addView(actionButton("Settings", "settings", false) { showSettings() }.apply { setTextColor(if (settings) Palette.teal else Palette.muted) }, LinearLayout.LayoutParams(0, dp(54), 1f))
    }

    private fun createVault() {
        authenticate("Create your private wallet", store::prepareCreate, store::create) {
            showWallet()
            notice("Wallet created on this device")
        }
    }

    private fun unlock(next: () -> Unit) {
        if (!store.exists()) return showLocked()
        authenticate("Unlock Kardo", store::prepareUnlock, store::unlock, next)
    }

    private fun freshUnlock(title: String, next: () -> Unit) {
        authenticate(title, store::prepareUnlock, store::unlock, next)
    }

    private fun authenticate(title: String, prepare: () -> Cipher, perform: (Cipher) -> VaultSession, next: () -> Unit) {
        if (busy || isFinishing) return
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (BiometricManager.from(this).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            notice("Set a secure screen lock in Android Settings to use Kardo.")
            return
        }
        val operation = startOperation() ?: return
        lifecycleScope.launch {
            // Always receive the prepared operation so cancellation can discard it.
            withContext(NonCancellable) preparePrompt@{
                val cipher = try {
                    withContext(Dispatchers.IO) { prepare() }
                } catch (error: Exception) {
                    if (completeOperation(operation)) showVaultError(error)
                    return@preparePrompt
                }
                if (!isCurrentOperation(operation)) {
                    store.cancelPreparedRestore(cipher)
                    return@preparePrompt
                }
                val authPrompt = BiometricPrompt(this@WalletActivity, ContextCompat.getMainExecutor(this@WalletActivity), object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        if (!isCurrentOperation(operation)) return
                        if (result.cryptoObject?.cipher !== cipher) {
                            store.cancelPreparedRestore(cipher)
                            if (completeOperation(operation)) notice("Authentication expired. Try again.")
                            return
                        }
                        lifecycleScope.launch {
                            // Close returned key material even if the activity is destroyed during IO.
                            withContext(NonCancellable) performAuth@{
                                val unlocked = try {
                                    withContext(Dispatchers.IO) { perform(cipher) }
                                } catch (error: Exception) {
                                    store.cancelPreparedRestore(cipher)
                                    if (completeOperation(operation)) showVaultError(error)
                                    return@performAuth
                                }
                                if (completeOperation(operation)) {
                                    session?.close()
                                    session = unlocked
                                    next()
                                } else unlocked.close()
                            }
                        }
                    }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        store.cancelPreparedRestore(cipher)
                        if (!completeOperation(operation)) return
                        if (errorCode != BiometricPrompt.ERROR_USER_CANCELED && errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON && errorCode != BiometricPrompt.ERROR_CANCELED) notice(errString.toString())
                        if (quick) finishAndRemoveTask()
                    }
                })
                prompt = authPrompt
                try {
                    authPrompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle(title)
                        .setSubtitle("Use a strong biometric or your phone’s screen lock")
                        .setAllowedAuthenticators(authenticators).build(), BiometricPrompt.CryptoObject(cipher))
                } catch (error: Exception) {
                    store.cancelPreparedRestore(cipher)
                    if (completeOperation(operation)) showVaultError(error)
                }
            }
        }
    }

    private fun startOperation(): Long? {
        if (busy || isFinishing || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return null
        busy = true
        return ++operationId
    }

    private fun isCurrentOperation(operation: Long): Boolean = operationId == operation && busy &&
        !isFinishing && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    private fun completeOperation(operation: Long): Boolean {
        if (!isCurrentOperation(operation)) return false
        prompt = null
        busy = false
        return true
    }

    private fun afterQuickUnlock() {
        showSearch()
    }

    private fun copyField(id: String, title: String, dismissAfterCopy: Boolean = true, valueOf: (CardRecord) -> String) {
        freshUnlock("Copy ${title.lowercase()}") {
            val value = cardById(id)?.let(valueOf)?.takeIf(String::isNotBlank) ?: return@freshUnlock
            if (dismissAfterCopy) activeDialog?.dismiss()
            putOnClipboard(value, title)
        }
    }

    private fun putOnClipboard(value: String, title: String) {
        val marker = UUID.randomUUID().toString()
        val clipboard = getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText("Kardo $title", value)
        clip.description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
            putString(CLIPBOARD_MARKER, marker)
        }
        clipboard.setPrimaryClip(clip)
        clipboardExpiry?.let(root::removeCallbacks)
        val expiry = Runnable {
            clipboardExpiry = null
            if (hasWindowFocus() && clipboard.primaryClipDescription?.extras?.getString(CLIPBOARD_MARKER) == marker) {
                clipboard.clearPrimaryClip()
            }
        }
        clipboardExpiry = expiry
        root.postDelayed(expiry, 45_000)
        haptic(HapticFeedbackConstants.CONFIRM)
        notice("$title copied")
    }

    private fun saveData(data: VaultData, next: () -> Unit) {
        val current = session ?: return
        val operation = startOperation() ?: return
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { current.save(data) }
                if (completeOperation(operation) && session === current) next()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (completeOperation(operation)) notice("Couldn’t save. Your previous cards are still safe. Unlock and try again.")
            }
        }
    }

    private fun chooseCardSource() {
        if (session == null || busy) return
        dismissDialogs()
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Add a card")
            .setItems(arrayOf("Take photo", "Choose photos", "Enter manually")) { chooser, source ->
                chooser.dismiss()
                if (session != null && !busy) {
                    when (source) {
                        0 -> startScan()
                        1 -> startScan(importPhotos = true)
                        2 -> {
                            haptic(HapticFeedbackConstants.CONTEXT_CLICK)
                            openEditor()
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .create()
        secureDialog(dialog)
    }

    private fun startScan(importPhotos: Boolean = false) {
        if (session == null || busy) return
        haptic(HapticFeedbackConstants.CONTEXT_CLICK)
        scanner.launch(Intent(this, ScanActivity::class.java).apply {
            if (importPhotos) putExtra(ScanActivity.EXTRA_IMPORT_PHOTOS, true)
        })
    }

    private fun beginExport() {
        val current = session ?: return
        val key = VaultStore.generateRecoveryKey()
        val body = column().apply { pad(6, 8) }
        body.addView(label("Keep this recovery key separately from your backup. It unlocks every card in that export.", 15f, Palette.muted))
        body.addSpace(18)
        body.addView(label(key, 16f, Palette.teal).apply { typeface = android.graphics.Typeface.MONOSPACE })
        body.addSpace(12)
        body.addView(actionButton("Copy recovery key", "copy", false) { putOnClipboard(key, "Recovery key") })
        body.addSpace(12)
        body.addView(actionButton("I saved the key · Export") {
            val operation = startOperation() ?: return@actionButton
            lifecycleScope.launch {
                val bytes = try {
                    withContext(Dispatchers.IO) { store.export(current, key) }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    if (completeOperation(operation)) notice("Unlock your wallet and try exporting again.")
                    return@launch
                }
                if (!completeOperation(operation) || session !== current) {
                    bytes.fill(0)
                    return@launch
                }
                pendingExport?.fill(0)
                pendingExport = bytes
                activeDialog?.dismiss()
                localExport.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/octet-stream"
                    putExtra(Intent.EXTRA_TITLE, "kardo-backup.kardo")
                    putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                })
            }
        }, LinearLayout.LayoutParams(-1, dp(54)))
        showDialog("Your recovery key", body)
    }

    private val localExport = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val bytes = pendingExport
        pendingExport = null
        val uri = result.data?.data
        if (result.resultCode == RESULT_OK && uri != null && bytes != null) lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) } }
                notice("Encrypted backup saved")
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                notice("Couldn’t save the backup. Try another local folder.")
            } finally {
                bytes.fill(0)
            }
        } else bytes?.fill(0)
    }

    private fun chooseImport() {
        activeDialog?.dismiss()
        val choose = {
            localImport.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            })
        }
        if (!store.exists()) choose()
        else secureDialog(MaterialAlertDialogBuilder(this).setTitle("Restore a wallet?")
            .setMessage("A successful restore replaces the cards on this phone. Export your current wallet first if you need to keep it.")
            .setNegativeButton("Cancel", null).setPositiveButton("Choose backup") { _, _ -> choose() }.create())
    }

    private val localImport = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        if (result.resultCode == RESULT_OK && uri != null) lifecycleScope.launch {
            val operation = startOperation() ?: return@launch
            try {
                val bytes = withContext(Dispatchers.IO) {
                    checkNotNull(contentResolver.openInputStream(uri)).use { input ->
                        val resultBytes = ByteArrayOutputStream()
                        val buffer = ByteArray(8_192)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            require(resultBytes.size() + read <= VaultStore.MAX_BACKUP_BYTES)
                            resultBytes.write(buffer, 0, read)
                        }
                        resultBytes.toByteArray()
                    }
                }
                if (completeOperation(operation)) askRecoveryKey(bytes) else bytes.fill(0)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (completeOperation(operation)) notice("Couldn’t read this Kardo backup.")
            }
        }
    }

    private fun askRecoveryKey(bytes: ByteArray) {
        val body = column().apply { pad(4, 8) }
        body.addView(label("Enter the recovery key you saved with this export.", 14f, Palette.muted))
        body.addSpace(18)
        val field = input("Recovery key", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, 100)
        field.tag = "recovery-key"
        body.addView(field)
        body.addSpace(18)
        body.addView(actionButton("Unlock and restore", "shield") {
            val key = field.editText!!.text.toString().trim()
            authenticate("Restore your Kardo wallet", { store.prepareRestore(bytes, key) }, store::restorePrepared) {
                activeDialog?.dismiss()
                haptic(HapticFeedbackConstants.CONFIRM)
                showWallet()
                notice("Wallet restored on this phone")
            }
        }, LinearLayout.LayoutParams(-1, dp(54)))
        showDialog("Restore encrypted backup", body)
    }

    private fun pinWidget() {
        val manager = getSystemService(AppWidgetManager::class.java)
        if (manager.isRequestPinAppWidgetSupported) manager.requestPinAppWidget(ComponentName(this, KardoWidget::class.java), null, null)
        else notice("Touch and hold your home screen, choose Widgets, then Kardo.")
    }

    private fun lock() {
        closeWallet()
        if (quick) finishAndRemoveTask() else showLocked()
    }

    private fun closeWallet() {
        operationId++
        busy = false
        prompt?.cancelAuthentication()
        prompt = null
        store.cancelPreparedRestore()
        dismissDialogs()
        browser?.clear()
        browser = null
        favoritePanel?.let(::clearSecurityGridViews)
        favoritePanel = null
        session?.close()
        session = null
    }

    private fun currentData(): VaultData? {
        val current = session ?: return null
        return try {
            current.data
        } catch (_: IllegalStateException) {
            lock()
            null
        }
    }

    private fun cardById(id: String): CardRecord? = currentData()?.cards?.find { it.id == id }

    private fun showVaultError(error: Exception) {
        val message = if (error is KeyPermanentlyInvalidatedException || error.cause is KeyPermanentlyInvalidatedException)
            "Your phone’s security key changed. Restore an encrypted backup to regain access."
        else "Couldn’t open the vault or backup. Check your recovery key and file. Existing data has been kept."
        val recoveryField = activeDialog?.window?.decorView?.findViewWithTag<TextInputLayout>("recovery-key")
        if (recoveryField != null) recoveryField.error = "Check the recovery key and backup file"
        else notice(message)
    }

    private fun input(title: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, max: Int = CardValidation.MAX_TEXT_LENGTH): TextInputLayout {
        return TextInputLayout(this).apply {
            hint = title
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            setBoxCornerRadii(dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat())
            boxStrokeColor = Palette.teal
            defaultHintTextColor = ColorStateList.valueOf(Palette.muted)
            addView(com.google.android.material.textfield.TextInputEditText(context).apply {
                inputType = type
                setText(value)
                setTextColor(Palette.text)
                textSize = 16f
                isSingleLine = true
                isSaveEnabled = false
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                filters = arrayOf(InputFilter.LengthFilter(max))
            }, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun showDialog(title: String, body: View): Dialog {
        dismissDialogs()
        val scroll = ScrollView(this).apply {
            isSaveEnabled = false
            setPadding(dp(20), 0, dp(20), dp(12))
            addView(body)
        }
        val dialog = MaterialAlertDialogBuilder(this).setTitle(title).setView(scroll).setNegativeButton("Close", null).create()
        secureDialog(dialog)
        return dialog
    }

    private fun secureDialog(dialog: Dialog) {
        activeDialog = dialog
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (!dialog.isShowing) dialog.show()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.window?.setHideOverlayWindows(true)
        dialogs.add(dialog)
        dialog.window?.decorView?.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) {
                clearSecurityGridViews(view)
                dialogs.remove(dialog)
                if (activeDialog === dialog) activeDialog = dialogs.lastOrNull { it.isShowing }
                view.removeOnAttachStateChangeListener(this)
            }
        })
    }

    private fun dismissDialogs() {
        cardMenu?.dismiss()
        cardMenu = null
        dialogs.toList().forEach { dialog ->
            dialog.window?.decorView?.let(::clearSecurityGridViews)
            dialog.dismiss()
        }
        dialogs.clear()
        activeDialog = null
    }

    private fun clearSecurityGridViews(view: View) {
        when (view) {
            is CardDetailsView -> view.clear()
            is SecurityGridEditor -> view.clear()
            is SecurityGridView -> view.clear()
            is ViewGroup -> for (index in 0 until view.childCount) clearSecurityGridViews(view.getChildAt(index))
        }
    }

    private fun actionButton(title: String, icon: String? = null, primary: Boolean = true, action: () -> Unit): MaterialButton =
        MaterialButton(this).apply {
            text = title
            isAllCaps = false
            textSize = 14f
            cornerRadius = dp(17)
            minHeight = dp(48)
            minimumHeight = dp(48)
            insetTop = 0
            insetBottom = 0
            setPadding(dp(16), 0, dp(16), 0)
            setTextColor(if (primary) Palette.background else Palette.text)
            backgroundTintList = ColorStateList.valueOf(if (primary) Palette.teal else Palette.surface)
            rippleColor = ColorStateList.valueOf(0x308FE4D2)
            contentDescription = title
            pressMotion()
            if (icon != null) {
                val glyph = Glyph(this@WalletActivity, icon, if (primary) Palette.background else Palette.teal)
                val size = dp(22)
                glyph.layout(0, 0, size, size)
                val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
                glyph.draw(android.graphics.Canvas(bitmap))
                this.icon = android.graphics.drawable.BitmapDrawable(resources, bitmap)
                iconTint = ColorStateList.valueOf(if (primary) Palette.background else Palette.teal)
                iconSize = dp(20)
                iconPadding = dp(8)
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            }
            setOnClickListener {
                haptic(HapticFeedbackConstants.CLOCK_TICK)
                action()
            }
        }

    private fun replace(screen: View, animate: Boolean = true) {
        root.removeAllViews()
        root.addView(screen, FrameLayout.LayoutParams(-1, -1))
        if (animate && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            screen.alpha = 0f
            screen.translationY = dp(8).toFloat()
            screen.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
    }

    private fun haptic(kind: Int) { root.performHapticFeedback(kind) }
    private fun notice(message: String) {
        val content = activeDialog?.takeIf { it.isShowing }?.window?.decorView
            ?.findViewById<View>(android.R.id.content) ?: root
        Snackbar.make(content, message, Snackbar.LENGTH_LONG)
            .setBackgroundTint(Palette.raised).setTextColor(Palette.text).apply {
                content.findViewWithTag<View>("card-details-actions")?.let(::setAnchorView)
            }.show()
    }
    private fun cardTitle(card: CardRecord): String = CardQuery.displayName(card)
}
