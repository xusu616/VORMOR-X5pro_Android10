package xusu616.vormor.scantranslate

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.FrameLayout
import android.widget.Toast
import xusu616.vormor.scantranslate.config.MenuIconStyle
import xusu616.vormor.scantranslate.config.MenuIconStyleStore
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors

/** Application menu, not a replacement for Android's Home or recent-app gestures. */
class MenuActivity : Activity() {
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        Ui.applyTheme(this)
        render()
    }

    private lateinit var items: LinearLayout
    private lateinit var store: ShortcutStore
    private lateinit var iconStyleStore: MenuIconStyleStore
    private var editing: AppShortcut? = null
    private var selectedIcon = ""
    private var pendingLabel = ""
    private var pendingPackage = ""
    private var pendingActivity = ""
    private var editorOpen = false
    private var choosingIcon = false
    private var draftFields: List<EditText> = emptyList()
    private val iconWorker = Executors.newSingleThreadExecutor()
    private val iconBitmaps = mutableListOf<Bitmap>()
    private var renderVersion = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyOrientation(this)
        store = ShortcutStore(this)
        iconStyleStore = MenuIconStyleStore(this)
        savedInstanceState?.let {
            selectedIcon = it.getString("draft_icon", "")
            pendingLabel = it.getString("draft_label", ""); pendingPackage = it.getString("draft_package", "")
            pendingActivity = it.getString("draft_activity", "")
            choosingIcon = it.getBoolean("choosing_icon")
            editing = store.load().firstOrNull { item -> item.id == it.getString("editing_id") }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.background)
            setPadding(d(12), d(10), d(12), d(10))
        }
        items = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        root.addView(HorizontalScrollView(this).apply { addView(items); isFillViewport = true },
            LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        if (savedInstanceState?.getBoolean("editor_open") == true) edit(editing, restoreDraft = true)
        releaseUnusedIconGrants()
    }

    override fun onResume() { super.onResume(); Ui.applyOrientation(this); Ui.immersive(this); render() }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) Ui.immersive(this) }
    @Suppress("DEPRECATION") override fun onBackPressed() = Unit

    private fun render() {
        renderVersion++
        items.removeAllViews()
        iconBitmaps.forEach(Bitmap::recycle); iconBitmaps.clear()
        val iconStyle = iconStyleStore.loadStyle()
        fun builtInTile(label: String, systemIcon: Int, lineIcon: Int, action: () -> Unit) {
            val icon = if (iconStyle == MenuIconStyle.LINE) lineIcon else systemIcon
            val card = tile(label, icon, action)
            // Built-in monochrome icons follow the palette; custom application images keep their colors.
            (card.getChildAt(0) as ImageView).setColorFilter(Ui.green)
        }
        builtInTile("翻译", android.R.drawable.ic_menu_edit, R.drawable.menu_line_translate) { open(MainActivity::class.java) }
        builtInTile("扫描", android.R.drawable.ic_menu_camera, R.drawable.menu_line_scan) { open(MainActivity::class.java, MainActivity.MANUAL_SCAN_ACTION) }
        builtInTile("图片", android.R.drawable.ic_menu_gallery, R.drawable.menu_line_image) { open(ImageTranslateActivity::class.java) }
        builtInTile("设置", android.R.drawable.ic_menu_preferences, R.drawable.menu_line_settings) { open(SettingsActivity::class.java) }
        builtInTile("更新", android.R.drawable.ic_popup_sync, R.drawable.menu_line_update) { open(UpdateActivity::class.java) }
        builtInTile(if (xusu616.vormor.scantranslate.config.SettingsStore(this).isStandbyEnabled()) "停用" else "待命",
            android.R.drawable.ic_lock_idle_alarm, R.drawable.menu_line_standby) { open(MainActivity::class.java, MainActivity.TOGGLE_STANDBY_ACTION) }
        builtInTile("生词", android.R.drawable.ic_menu_agenda, R.drawable.menu_line_vocabulary) { open(VocabularyActivity::class.java) }
        builtInTile("背单词", android.R.drawable.ic_menu_recent_history, R.drawable.menu_line_study) { open(StudyActivity::class.java) }
        for (shortcut in store.load()) {
            val card = tile(shortcut.label, android.R.drawable.sym_def_app_icon) { launch(shortcut) }
            val icon = card.getChildAt(0) as ImageView
            if (shortcut.iconUri.isNotEmpty()) loadIcon(icon, shortcut.iconUri)
            else try { icon.setImageDrawable(packageManager.getActivityIcon(shortcut.component())) }
            catch (_: android.content.pm.PackageManager.NameNotFoundException) { card.contentDescription = "${shortcut.label}（目标应用不可用）" }
            card.setOnLongClickListener {
                PopupMenu(android.view.ContextThemeWrapper(this, R.style.WordPopupTheme), card).apply {
                    menu.add("编辑").setOnMenuItemClickListener { edit(shortcut); true }
                    menu.add("删除").setOnMenuItemClickListener {
                        Ui.showDialog(AlertDialog.Builder(this@MenuActivity).setMessage("删除菜单里的“${shortcut.label}”快捷方式？")
                            .setPositiveButton("删除") { _, _ -> store.remove(shortcut.id); releaseUnusedIconGrants(); render() }
                            .setNegativeButton("取消", null))
                        true
                    }
                    setOnDismissListener { Ui.immersive(this@MenuActivity) }
                }.show(); true
            }
        }
        builtInTile("添加快捷方式", android.R.drawable.ic_input_add, R.drawable.menu_line_add) { edit(null) }
    }

    private fun tile(label: String, icon: Int, action: () -> Unit): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = Ui.card()
            setPadding(d(12), d(16), d(12), d(16)); isClickable = true; isFocusable = true
            contentDescription = label; setOnClickListener { action() }
        }
        card.addView(ImageView(this).apply { setImageResource(icon) }, LinearLayout.LayoutParams(d(48), d(48)))
        card.addView(Ui.text(this, label, 17f).apply { gravity = Gravity.CENTER; maxLines = 2 },
            LinearLayout.LayoutParams(-1, d(54)))
        items.addView(card, LinearLayout.LayoutParams(d(122), d(156)).apply { rightMargin = d(10) })
        return card
    }

    private fun open(type: Class<out Activity>, action: String? = null) {
        startActivity(Intent(this, type).setAction(action).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    private fun launch(shortcut: AppShortcut) {
        try { startActivity(Intent().setComponent(shortcut.component()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: ActivityNotFoundException) { Toast.makeText(this, "目标 Activity 不存在，请长按图标编辑", Toast.LENGTH_LONG).show() }
        catch (_: SecurityException) { Toast.makeText(this, "目标 Activity 不允许外部启动，请选择公开入口", Toast.LENGTH_LONG).show() }
    }

    private fun edit(shortcut: AppShortcut?, restoreDraft: Boolean = false) {
        editorOpen = true
        editing = shortcut
        if (!restoreDraft) {
            selectedIcon = shortcut?.iconUri ?: ""
            pendingLabel = shortcut?.label ?: ""; pendingPackage = shortcut?.packageName ?: ""; pendingActivity = shortcut?.activityName ?: ""
        }
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(d(16), 0, d(16), 0) }
        fun field(hint: String, value: String) = EditText(this).apply {
            this.hint = hint; setText(value); isSingleLine = true; setTextColor(Ui.ink)
            form.addView(this, LinearLayout.LayoutParams(-1, d(40)))
        }
        val label = field("名称", pendingLabel)
        val packageName = field("包名", pendingPackage)
        val activityName = field("Activity（完整名称或 .MainActivity）", pendingActivity)
        val formFields = listOf(label, packageName, activityName)
        draftFields = formFields
        val chooseApp = Ui.button(this, "从已安装应用选择").apply { setOnClickListener {
            val apps = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .sortedBy { it.loadLabel(packageManager).toString() }
            Ui.showDialog(AlertDialog.Builder(this@MenuActivity).setTitle("公开应用入口")
                .setItems(apps.map { it.loadLabel(packageManager).toString() }.toTypedArray()) { _, index ->
                    val app = apps[index]; label.setText(app.loadLabel(packageManager)); packageName.setText(app.activityInfo.packageName)
                    activityName.setText(app.activityInfo.name)
                }.setNegativeButton("取消", null))
        } }
        form.addView(chooseApp, 0, LinearLayout.LayoutParams(-1, d(38)))
        val dialog = Ui.showDialog(AlertDialog.Builder(this).setTitle(if (shortcut == null) "添加快捷方式" else "编辑快捷方式")
            .setView(ScrollView(this).apply { addView(form, FrameLayout.LayoutParams(-1, -2)) })
            .setPositiveButton("保存", null).setNegativeButton("取消", null)
            .setNeutralButton(if (selectedIcon.isEmpty()) "选图标" else "换图标", null))
        dialog.setOnDismissListener {
            // Dialog dismiss is queued. A replacement editor owns its own fields.
            if (draftFields !== formFields) return@setOnDismissListener
            captureDraft()
            draftFields = emptyList()
            editorOpen = false
            if (!choosingIcon) { selectedIcon = ""; editing = null; releaseUnusedIconGrants() }
            Ui.immersive(this)
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            captureDraft()
            choosingIcon = true
            dialog.dismiss()
            try {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
                    .addCategory(Intent.CATEGORY_OPENABLE), ICON_REQUEST)
            } catch (_: ActivityNotFoundException) {
                choosingIcon = false
                edit(editing, restoreDraft = true)
                Toast.makeText(this, "系统没有图片选择器，可先使用应用原有图标", Toast.LENGTH_LONG).show()
            }
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (label.text.isBlank() || packageName.text.isBlank() || activityName.text.isBlank()) {
                Toast.makeText(this, "请填写名称、包名和 Activity", Toast.LENGTH_SHORT).show(); return@setOnClickListener
            }
            store.save(AppShortcut(shortcut?.id ?: UUID.randomUUID().toString(), label.text.toString().trim(),
                packageName.text.toString().trim(), activityName.text.toString().trim(), selectedIcon))
            dialog.dismiss(); render()
        }
    }

    @Suppress("DEPRECATION") override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != ICON_REQUEST) return
        choosingIcon = false
        if (resultCode == RESULT_OK && data?.data != null) {
            val uri = data.data!!
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                selectedIcon = uri.toString()
                store.rememberIconGrant(selectedIcon)
            }
            catch (_: SecurityException) { Toast.makeText(this, "图片提供方不允许保存访问，请重新选择图标", Toast.LENGTH_LONG).show() }
        }
        edit(editing, restoreDraft = true)
        releaseUnusedIconGrants()
    }

    private fun captureDraft() {
        if (draftFields.isEmpty()) return
        pendingLabel = draftFields[0].text.toString()
        pendingPackage = draftFields[1].text.toString()
        pendingActivity = draftFields[2].text.toString()
    }

    private fun releaseUnusedIconGrants() {
        val referenced = store.load().map { it.iconUri }.toSet() +
            if (editorOpen || choosingIcon) setOf(selectedIcon) else emptySet()
        for (value in store.ownedIconGrants() - referenced) {
            val uri = Uri.parse(value)
            if (contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }) {
                try { contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                catch (_: SecurityException) { android.util.Log.d("Menu", "图标读取授权已由提供方撤销") }
            }
            store.forgetIconGrant(value)
        }
    }

    private fun loadIcon(view: ImageView, value: String) {
        val version = renderVersion
        iconWorker.execute {
        try {
            val uri = Uri.parse(value)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Invalid icon")
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 256) sample *= 2
            val bitmap = contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: throw IOException("Unreadable icon")
            runOnUiThread {
                if (!isDestroyed && version == renderVersion) { iconBitmaps.add(bitmap); view.setImageBitmap(bitmap) }
                else bitmap.recycle()
            }
        } catch (_: IOException) { runOnUiThread { if (!isDestroyed) view.contentDescription = "自定义图标不可读，请长按重新选择" } }
        catch (_: SecurityException) { runOnUiThread { if (!isDestroyed) view.contentDescription = "图标访问已失效，请长按重新选择" } }
        }
    }

    override fun onDestroy() {
        iconWorker.shutdownNow()
        items.removeAllViews()
        iconBitmaps.forEach(Bitmap::recycle); iconBitmaps.clear()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        captureDraft()
        outState.putString("draft_icon", selectedIcon); outState.putString("draft_label", pendingLabel)
        outState.putString("draft_package", pendingPackage); outState.putString("draft_activity", pendingActivity)
        outState.putString("editing_id", editing?.id)
        outState.putBoolean("editor_open", editorOpen)
        outState.putBoolean("choosing_icon", choosingIcon)
        super.onSaveInstanceState(outState)
    }

    private fun d(value: Int) = Ui.dp(this, value)
    companion object { private const val ICON_REQUEST = 31 }
}
