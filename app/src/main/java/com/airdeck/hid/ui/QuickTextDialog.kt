package com.airdeck.hid.ui

import android.content.ClipboardManager
import android.content.Context
import android.view.LayoutInflater
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.LifecycleCoroutineScope
import com.airdeck.hid.R
import com.airdeck.hid.data.HostOsPreset
import com.airdeck.hid.databinding.DialogQuickTextBinding
import com.airdeck.hid.hid.BluetoothHidController
import com.airdeck.hid.hid.HidKeyCodes
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

object QuickTextDialog {

    private data class ComboMacro(
        val label: String,
        val modMask: Int,
        val keyCode: Int
    )

    fun show(
        context: Context,
        lifecycleScope: LifecycleCoroutineScope,
        osPreset: HostOsPreset
    ) {
        val binding = DialogQuickTextBinding.inflate(LayoutInflater.from(context))
        var typingJob: Job? = null

        val primaryMod = if (osPreset == HostOsPreset.MACOS) {
            HidKeyCodes.MOD_LEFT_GUI
        } else {
            HidKeyCodes.MOD_LEFT_CTRL
        }
        val primaryName = if (osPreset == HostOsPreset.MACOS) "⌘" else "Ctrl"

        val combos = listOf(
            ComboMacro("$primaryName+C", primaryMod, HidKeyCodes.KEY_C),
            ComboMacro("$primaryName+V", primaryMod, HidKeyCodes.KEY_V),
            ComboMacro("$primaryName+X", primaryMod, HidKeyCodes.KEY_X),
            ComboMacro("$primaryName+A", primaryMod, HidKeyCodes.KEY_A),
            ComboMacro("$primaryName+Z", primaryMod, HidKeyCodes.KEY_Z),
            ComboMacro("Alt+Tab", HidKeyCodes.MOD_LEFT_ALT, HidKeyCodes.KEY_TAB),
            ComboMacro("Ctrl+Alt+Del", HidKeyCodes.MOD_LEFT_CTRL or HidKeyCodes.MOD_LEFT_ALT, HidKeyCodes.KEY_DELETE),
            ComboMacro("Win/⌘+Space", HidKeyCodes.MOD_LEFT_GUI, HidKeyCodes.KEY_SPACE),
            ComboMacro("Enter", 0, HidKeyCodes.KEY_ENTER)
        )

        val density = context.resources.displayMetrics.density
        for (macro in combos) {
            val chip = TextView(context).apply {
                text = macro.label
                setTextColor(context.getColor(R.color.text_primary))
                textSize = 12f
                setBackgroundResource(R.drawable.bg_rail_btn)
                setPadding((12 * density).toInt(), (7 * density).toInt(), (12 * density).toInt(), (7 * density).toInt())
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = (8 * density).toInt()
                }
                layoutParams = lp
                setOnClickListener {
                    BluetoothHidController.tapKeyCombo(macro.modMask, macro.keyCode)
                }
            }
            binding.comboChipsContainer.addView(chip)
        }

        binding.btnPasteClipboard.setOnClickListener {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clipText = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
            if (!clipText.isNullOrEmpty()) {
                val input = binding.etQuickText
                val limit = 4096
                input.setText(clipText.take(limit).toString())
                input.setSelection(input.length())
                binding.tvTypingStatus.text = if (clipText.length > limit) context.getString(R.string.clip_limit, limit) else ""
            } else {
                Toast.makeText(context, context.getString(R.string.clip_empty), Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnSendQuickText.setOnClickListener {
            if (typingJob?.isActive == true) {
                typingJob?.cancel()
                typingJob = null
                binding.btnSendQuickText.text = context.getString(R.string.btn_send_text)
                binding.tvTypingStatus.text = context.getString(R.string.send_cancelled)
                return@setOnClickListener
            }

            val raw = binding.etQuickText.text?.toString().orEmpty()
            if (raw.isEmpty()) return@setOnClickListener

            val asciiCount = raw.count { HidKeyCodes.charToHid(it) != null }
            if (asciiCount == 0) {
                binding.tvTypingStatus.text = context.getString(R.string.ascii_only)
                return@setOnClickListener
            }

            binding.btnSendQuickText.text = context.getString(R.string.btn_cancel_send)
            typingJob = lifecycleScope.launch {
                val sent = BluetoothHidController.typeAsciiText(raw) { done, total ->
                    binding.tvTypingStatus.text = context.getString(R.string.sending, done, total)
                }
                binding.btnSendQuickText.text = context.getString(R.string.btn_send_text)
                if (sent < asciiCount) {
                    binding.tvTypingStatus.text = context.getString(R.string.stopped, sent, asciiCount)
                    return@launch
                }
                val skipped = raw.length - sent
                binding.tvTypingStatus.text = if (skipped > 0) {
                    context.getString(R.string.skipped, sent, skipped)
                } else {
                    context.getString(R.string.sent_text, sent)
                }
            }
        }

        val dialog = MaterialAlertDialogBuilder(context, R.style.Theme_AirDeckHID_Dialog)
            .setView(binding.root)
            .create()

        binding.btnCloseQuickText.setOnClickListener {
            dialog.dismiss()
        }

        dialog.setOnShowListener {
            applyLandscapeDialogWidth(dialog, context)
        }
        dialog.setOnDismissListener {
            typingJob?.cancel()
        }
        dialog.show()
    }
}
