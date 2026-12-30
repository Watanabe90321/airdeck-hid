package com.airdeck.hid.ui

import android.view.Gravity
import android.widget.TextView
import android.widget.GridLayout
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import android.view.View
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import android.content.res.Configuration
import android.view.LayoutInflater
import android.widget.LinearLayout
import android.widget.SeekBar
import androidx.core.view.isVisible
import com.airdeck.hid.R
import com.airdeck.hid.data.AppPreferences
import com.airdeck.hid.data.HostOsPreset
import com.airdeck.hid.data.StylusButtonMode
import com.airdeck.hid.data.TabletAspectMode
import com.airdeck.hid.data.TabletRotation
import com.airdeck.hid.databinding.DialogSettingsBinding
import com.airdeck.hid.util.DeviceCapabilities
import java.util.Locale

/** Activity-owned modal panel. No extra window or system-bar focus changes. */
class SettingsDialog(
    private val context: AppCompatActivity,
    private val prefs: AppPreferences,
    private val background: View
) {
    private val host = context.findViewById<FrameLayout>(android.R.id.content)
    private var panel: DialogSettingsBinding? = null
    private var previousAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = dismiss()
    }
    private val overlay = object : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val h = MeasureSpec.getSize(heightMeasureSpec)
            val portrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
            panel?.root?.layoutParams?.apply {
                width = (w * (if (portrait) 0.94f else 0.84f)).toInt()
                    .coerceAtMost((700 * resources.displayMetrics.density).toInt())
                height = (h * 0.88f).toInt()
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }.apply {
        visibility = View.INVISIBLE
        setBackgroundColor(0xAD000000.toInt())
        isFocusableInTouchMode = true
        // Consume stylus hover outside the panel instead of routing it to the tablet.
        setOnHoverListener { _, _ -> true }
        setOnClickListener { dismiss() }
    }

    init {
        context.onBackPressedDispatcher.addCallback(context, back)
        host.addView(overlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        warmUp()
    }

    private fun warmUp() {
        host.post {
            android.os.Looper.myQueue().addIdleHandler {
                if (host.isAttachedToWindow && !context.isDestroyed) prepare()
                false
            }
        }
    }

    fun onConfigurationChanged() {
        overlay.removeAllViews()
        panel = null
        if (back.isEnabled) prepare() else warmUp()
    }

    val isOpen get() = back.isEnabled

    private fun bindLanguage(binding: DialogSettingsBinding) {
        val options = linkedMapOf(
            "" to context.getString(R.string.system_language),
            "zh-Hans" to "简体中文", "zh-Hant" to "繁體中文",
            "en" to "English", "ja" to "日本語", "ko" to "한국어"
        )
        val locale = AppCompatDelegate.getApplicationLocales()[0]
        val current = when (locale?.language) {
            "zh" -> if (locale.script == "Hant" ||
                (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO")))
                "zh-Hant" else "zh-Hans"
            else -> locale?.language.orEmpty().takeIf { it in options }.orEmpty()
        }
        fun expand(open: Boolean) {
            binding.languageOptions.isVisible = open
            binding.languageValue.text = options.getValue(current) + if (open) "  ▴" else "  ▾"
        }
        expand(false)
        binding.languageRow.setOnClickListener { expand(!binding.languageOptions.isVisible) }
        for ((tag, label) in options) {
            binding.languageOptions.addView(TextView(context).apply {
                text = if (current == tag) "✓  $label" else label
                isSelected = current == tag
                gravity = Gravity.CENTER
                minHeight = (48 * resources.displayMetrics.density).toInt()
                setPadding(4, 0, 4, 0)
                setTextColor(context.getColor(if (isSelected) R.color.text_primary else R.color.text_secondary))
                setBackgroundResource(R.drawable.bg_rail_btn)
                isFocusable = true
                setOnClickListener {
                    expand(false)
                    if (tag != current) {
                        binding.languageValue.text = "$label  ▾"
                        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
                    }
                }
            }, GridLayout.LayoutParams().apply {
                width = 0
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                val gap = (2 * context.resources.displayMetrics.density).toInt()
                setMargins(gap, gap, gap, gap)
            })
        }
    }

    fun show() {
        if (back.isEnabled) return
        prepare()
        previousAccessibility = background.importantForAccessibility
        background.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        back.isEnabled = true
        overlay.visibility = View.VISIBLE
        overlay.requestFocus()
    }

    private fun dismiss() {
        if (!back.isEnabled) return
        overlay.visibility = View.INVISIBLE
        background.importantForAccessibility = previousAccessibility
        back.isEnabled = false
    }

    // The tablet rail can also change these two settings while the panel is hidden.
    fun syncTabletControls(aspect: TabletAspectMode, rotation: TabletRotation) {
        val binding = panel ?: return
        if (!binding.tabletSettingsSection.isVisible) return
        binding.rgTabletAspect.check(when (aspect) {
            TabletAspectMode.RATIO_16_9 -> R.id.rbAspect169
            TabletAspectMode.RATIO_16_10 -> R.id.rbAspect1610
            TabletAspectMode.FULL -> R.id.rbAspectFull
        })
        binding.rgTabletRotation.check(when (rotation) {
            TabletRotation.DEG_0 -> R.id.rbRot0
            TabletRotation.DEG_90 -> R.id.rbRot90
            TabletRotation.DEG_180 -> R.id.rbRot180
            TabletRotation.DEG_270 -> R.id.rbRot270
        })
    }

    private fun prepare() {
        if (panel != null) return
        val binding = DialogSettingsBinding.inflate(LayoutInflater.from(context), overlay, false)
        panel = binding
        val current = prefs.settings.value

        when (current.hostOsPreset) {
            HostOsPreset.WINDOWS -> binding.rbWindows.isChecked = true
            HostOsPreset.MACOS -> binding.rbMacos.isChecked = true
            HostOsPreset.LINUX -> binding.rbLinux.isChecked = true
        }

        binding.rgHostOs.setOnCheckedChangeListener { _, checkedId ->
            val preset = when (checkedId) {
                R.id.rbMacos -> HostOsPreset.MACOS
                R.id.rbLinux -> HostOsPreset.LINUX
                else -> HostOsPreset.WINDOWS
            }
            prefs.update { it.copy(hostOsPreset = preset) }
        }

        fun formatFactor(v: Float) = String.format(Locale.US, "%.1fx", v)

        binding.seekSensitivity.progress = ((current.pointerSensitivity - 0.4f) * 10f).toInt().coerceIn(0, 26)
        binding.tvSensitivityValue.text = "${context.getString(R.string.label_sensitivity)}: ${formatFactor(current.pointerSensitivity)}"
        binding.seekSensitivity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val factor = 0.4f + progress * 0.1f
                binding.tvSensitivityValue.text = "${context.getString(R.string.label_sensitivity)}: ${formatFactor(factor)}"
                if (fromUser) prefs.update { it.copy(pointerSensitivity = factor) }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.seekScrollSpeed.progress = ((current.scrollSpeed - 0.4f) * 10f).toInt().coerceIn(0, 26)
        binding.tvScrollSpeedValue.text = "${context.getString(R.string.label_scroll_speed)}: ${formatFactor(current.scrollSpeed)}"
        binding.seekScrollSpeed.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val factor = 0.4f + progress * 0.1f
                binding.tvScrollSpeedValue.text = "${context.getString(R.string.label_scroll_speed)}: ${formatFactor(factor)}"
                if (fromUser) prefs.update { it.copy(scrollSpeed = factor) }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.swPointerAccel.isChecked = current.pointerAcceleration
        binding.swPointerAccel.setOnCheckedChangeListener { _, checked ->
            prefs.update { it.copy(pointerAcceleration = checked) }
        }

        binding.swNaturalScroll.isChecked = current.naturalScroll
        binding.swNaturalScroll.setOnCheckedChangeListener { _, checked ->
            prefs.update { it.copy(naturalScroll = checked) }
        }

        binding.swTapToClick.isChecked = current.tapToClick
        binding.swTapToClick.setOnCheckedChangeListener { _, checked ->
            prefs.update { it.copy(tapToClick = checked) }
        }

        binding.swShowButtons.isChecked = current.showMouseButtons
        binding.swShowButtons.setOnCheckedChangeListener { _, checked ->
            prefs.update { it.copy(showMouseButtons = checked) }
        }

        binding.swEdgeScroll.isChecked = current.showEdgeScrollZone
        binding.swEdgeScroll.setOnCheckedChangeListener { _, checked ->
            prefs.update { it.copy(showEdgeScrollZone = checked) }
        }

        binding.swShortcutRail.isChecked = current.showShortcutRail
        binding.swShortcutRail.setOnCheckedChangeListener { _, checked ->
            prefs.update { it.copy(showShortcutRail = checked) }
        }

        binding.swSplitLeftHanded.isChecked = current.splitLeftHanded
        binding.swSplitLeftHanded.setOnCheckedChangeListener { _, checked ->
            prefs.update { it.copy(splitLeftHanded = checked) }
        }

        binding.swHaptic.isChecked = current.hapticFeedback
        binding.swHaptic.setOnCheckedChangeListener { _, checked ->
            prefs.update { it.copy(hapticFeedback = checked) }
        }

        binding.swKeepScreenOn.isChecked = current.keepScreenOn
        binding.swKeepScreenOn.setOnCheckedChangeListener { _, checked ->
            prefs.update { it.copy(keepScreenOn = checked) }
        }

        binding.swAllowPortrait.isChecked = current.allowPortrait
        binding.swAllowPortrait.setOnCheckedChangeListener { _, checked ->
            prefs.update { it.copy(allowPortrait = checked) }
        }

        val tabletSupported = DeviceCapabilities.isTabletModeSupported()
        binding.tabletSettingsSection.isVisible = tabletSupported
        if (tabletSupported) {
            when (current.tabletAspectMode) {
                TabletAspectMode.RATIO_16_9 -> binding.rbAspect169.isChecked = true
                TabletAspectMode.RATIO_16_10 -> binding.rbAspect1610.isChecked = true
                TabletAspectMode.FULL -> binding.rbAspectFull.isChecked = true
            }
            binding.rgTabletAspect.setOnCheckedChangeListener { _, checkedId ->
                val aspect = when (checkedId) {
                    R.id.rbAspect1610 -> TabletAspectMode.RATIO_16_10
                    R.id.rbAspectFull -> TabletAspectMode.FULL
                    else -> TabletAspectMode.RATIO_16_9
                }
                if (prefs.settings.value.tabletAspectMode != aspect) prefs.update { it.copy(tabletAspectMode = aspect) }
            }

            when (current.tabletRotation) {
                TabletRotation.DEG_0 -> binding.rbRot0.isChecked = true
                TabletRotation.DEG_90 -> binding.rbRot90.isChecked = true
                TabletRotation.DEG_180 -> binding.rbRot180.isChecked = true
                TabletRotation.DEG_270 -> binding.rbRot270.isChecked = true
            }
            binding.rgTabletRotation.setOnCheckedChangeListener { _, checkedId ->
                val rot = when (checkedId) {
                    R.id.rbRot90 -> TabletRotation.DEG_90
                    R.id.rbRot180 -> TabletRotation.DEG_180
                    R.id.rbRot270 -> TabletRotation.DEG_270
                    else -> TabletRotation.DEG_0
                }
                if (prefs.settings.value.tabletRotation != rot) prefs.update { it.copy(tabletRotation = rot) }
            }

            when (current.tabletStylusButtonMode) {
                StylusButtonMode.ERASER -> binding.rbStylusBtnEraser.isChecked = true
                StylusButtonMode.BARREL -> binding.rbStylusBtnBarrel.isChecked = true
            }
            binding.rgStylusButtonMode.setOnCheckedChangeListener { _, checkedId ->
                val mode = if (checkedId == R.id.rbStylusBtnBarrel) {
                    StylusButtonMode.BARREL
                } else {
                    StylusButtonMode.ERASER
                }
                prefs.update { it.copy(tabletStylusButtonMode = mode) }
            }

            binding.swTabletStylusOnly.isChecked = current.tabletStylusOnly
            binding.swTabletStylusOnly.setOnCheckedChangeListener { _, checked ->
                prefs.update { it.copy(tabletStylusOnly = checked) }
            }

            binding.swTabletStrokePreview.isChecked = current.tabletShowStrokePreview
            binding.swTabletStrokePreview.setOnCheckedChangeListener { _, checked ->
                prefs.update { it.copy(tabletShowStrokePreview = checked) }
            }

            binding.swTabletTilt.isChecked = current.tabletTiltEnabled
            binding.swTabletTilt.setOnCheckedChangeListener { _, checked ->
                prefs.update { it.copy(tabletTiltEnabled = checked) }
            }
        }

        val isPortrait = context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        if (isPortrait) {
            binding.rgHostOs.orientation = LinearLayout.VERTICAL
            binding.rgTabletAspect.orientation = LinearLayout.VERTICAL
            binding.rgTabletRotation.orientation = LinearLayout.VERTICAL
            binding.rgStylusButtonMode.orientation = LinearLayout.VERTICAL
            binding.slidersRow.orientation = LinearLayout.VERTICAL
            binding.switchesColumnsRow.orientation = LinearLayout.VERTICAL

            val fullWidthLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            binding.sliderSensitivityCol.layoutParams = LinearLayout.LayoutParams(fullWidthLp)
            binding.sliderScrollCol.layoutParams = LinearLayout.LayoutParams(fullWidthLp)
            binding.switchesLeftCol.layoutParams = LinearLayout.LayoutParams(fullWidthLp)
            binding.switchesRightCol.layoutParams = LinearLayout.LayoutParams(fullWidthLp)

            listOf(
                binding.rbWindows, binding.rbMacos, binding.rbLinux,
                binding.rbAspect169, binding.rbAspect1610, binding.rbAspectFull,
                binding.rbRot0, binding.rbRot90, binding.rbRot180, binding.rbRot270,
                binding.rbStylusBtnEraser, binding.rbStylusBtnBarrel
            ).forEach { rb ->
                rb.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
        }

        bindLanguage(binding)
        binding.btnCloseSettings.setOnClickListener { dismiss() }
        binding.root.isClickable = true
        binding.root.accessibilityPaneTitle = context.getString(R.string.dialog_settings_title)
        overlay.addView(binding.root, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
    }
}
