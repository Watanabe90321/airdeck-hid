package com.airdeck.hid.ui

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.airdeck.hid.R
import com.airdeck.hid.databinding.DialogDevicesBinding
import com.airdeck.hid.hid.BluetoothHidController
import com.airdeck.hid.hid.BondedDeviceInfo
import com.airdeck.hid.hid.HidConnectionState
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

object DeviceConnectDialog {

    fun show(
        context: Context,
        lifecycleScope: LifecycleCoroutineScope,
        onRequestDiscoverable: (Intent) -> Unit
    ) {
        val binding = DialogDevicesBinding.inflate(LayoutInflater.from(context))
        val adapter = BondedDeviceAdapter { device ->
            BluetoothHidController.connect(device.address)
        }
        binding.rvBondedDevices.layoutManager = LinearLayoutManager(context)
        binding.rvBondedDevices.adapter = adapter

        var observerJob: Job? = null

        val dialog: AlertDialog = MaterialAlertDialogBuilder(context, R.style.Theme_AirDeckHID_Dialog)
            .setView(binding.root)
            .create()

        binding.btnCloseDevicesDialog.setOnClickListener {
            dialog.dismiss()
        }

        binding.btnDiscoverable.setOnClickListener {
            val intent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
            }
            onRequestDiscoverable(intent)
        }

        binding.btnRefreshDevices.setOnClickListener {
            BluetoothHidController.refreshBondedDevices()
        }

        binding.btnResetHid.setOnClickListener {
            BluetoothHidController.reRegisterHidApp()
        }

        binding.btnDisconnectDevice.setOnClickListener {
            BluetoothHidController.disconnect()
        }

        dialog.setOnShowListener {
            applyResponsiveDevicesDialogLayout(dialog, binding, context)
            BluetoothHidController.refreshBondedDevices()
            observerJob = lifecycleScope.launch {
                BluetoothHidController.state.collectLatest { state ->
                    binding.tvDialogStatus.text = context.getString(state.statusMessage)
                    val isConnected = state.connectionState == HidConnectionState.CONNECTED
                    val connecting = state.connectionState == HidConnectionState.CONNECTING
                    val busy = connecting || state.connectionState == HidConnectionState.DISCONNECTING
                    binding.btnDiscoverable.isEnabled = state.isAppRegistered && !busy
                    binding.btnResetHid.isEnabled = !busy
                    binding.activeConnectionRow.isVisible = isConnected || connecting
                    binding.btnDisconnectDevice.text = if (connecting) context.getString(R.string.cancel) else context.getString(R.string.action_disconnect)
                    if (connecting) binding.tvActiveDevice.text = context.getString(state.statusMessage)
                    if (isConnected) {
                        binding.tvActiveDevice.text =
                            context.getString(R.string.connected_to, state.connectedDeviceName ?: state.connectedDeviceAddress.orEmpty())
                    }

                    binding.tvBondedHeader.text = context.getString(R.string.paired_count, state.bondedDevices.size)
                    adapter.submit(
                        list = state.bondedDevices,
                        connectedAddress = state.connectedDeviceAddress,
                        connecting = busy
                    )
                    binding.tvEmptyDevices.isVisible = state.bondedDevices.isEmpty()
                    binding.rvBondedDevices.isVisible = state.bondedDevices.isNotEmpty()
                }
            }
        }

        dialog.setOnDismissListener {
            observerJob?.cancel()
        }

        dialog.show()
    }

    private fun applyResponsiveDevicesDialogLayout(
        dialog: AlertDialog,
        binding: DialogDevicesBinding,
        context: Context
    ) {
        val metrics = context.resources.displayMetrics
        val density = metrics.density
        val isPortrait = context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        if (isPortrait) {
            binding.devicesBodyContainer.orientation = LinearLayout.VERTICAL
            binding.devicesLeftPanel.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            binding.devicesPanelSpacer.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (10 * density).toInt()
            )
            binding.devicesRightPanel.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            val width = (metrics.widthPixels * 0.94f).toInt()
            val height = (metrics.heightPixels * 0.82f).toInt()
            dialog.window?.setLayout(width, height)
        } else {
            binding.devicesBodyContainer.orientation = LinearLayout.HORIZONTAL
            binding.devicesLeftPanel.layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                0.42f
            )
            binding.devicesPanelSpacer.layoutParams = LinearLayout.LayoutParams(
                (12 * density).toInt(),
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            binding.devicesRightPanel.layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                0.58f
            )
            val width = (metrics.widthPixels * 0.88f).toInt().coerceAtMost((740 * density).toInt())
            val height = (metrics.heightPixels * 0.88f).toInt().coerceAtMost((420 * density).toInt())
            dialog.window?.setLayout(width, height)
        }
    }

    private class BondedDeviceAdapter(
        private val onClick: (BondedDeviceInfo) -> Unit
    ) : RecyclerView.Adapter<BondedDeviceAdapter.VH>() {

        private var items: List<BondedDeviceInfo> = emptyList()
        private var activeAddress: String? = null
        private var isConnecting: Boolean = false

        fun submit(list: List<BondedDeviceInfo>, connectedAddress: String?, connecting: Boolean) {
            items = list
            activeAddress = connectedAddress
            isConnecting = connecting
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_bluetooth_device, parent, false)
            return VH(view)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            val isConnected = item.address == activeAddress
            val ctx = holder.itemView.context
            holder.name.text = item.name.ifBlank { ctx.getString(R.string.unnamed) }
            holder.meta.text = "${ctx.getString(item.deviceClassLabel)} · ${item.address}"
            if (isConnected) {
                holder.action.text = ctx.getString(R.string.connected)
                holder.action.setTextColor(ContextCompat.getColor(ctx, R.color.status_connected))
            } else if (isConnecting) {
                holder.action.text = ctx.getString(R.string.wait_device)
                holder.action.setTextColor(ContextCompat.getColor(ctx, R.color.accent))
            } else {
                holder.action.text = ctx.getString(R.string.connect_device)
                holder.action.setTextColor(ContextCompat.getColor(ctx, R.color.accent))
            }
            holder.itemView.setOnClickListener { if (!isConnecting && !isConnected) onClick(item) }
            holder.itemView.isEnabled = !isConnecting && !isConnected
        }

        override fun getItemCount(): Int = items.size

        class VH(view: View) : RecyclerView.ViewHolder(view) {
            val name: TextView = view.findViewById(R.id.tvDeviceName)
            val meta: TextView = view.findViewById(R.id.tvDeviceMeta)
            val action: TextView = view.findViewById(R.id.tvDeviceAction)
        }
    }
}

internal fun applyLandscapeDialogWidth(dialog: AlertDialog, context: Context) {
    val metrics = context.resources.displayMetrics
    val isPortrait = context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
    val widthRatio = if (isPortrait) 0.94f else 0.82f
    val maxWidth = (metrics.widthPixels * widthRatio).toInt().coerceAtMost((680 * metrics.density).toInt())
    dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
    dialog.window?.setLayout(maxWidth, WindowManager.LayoutParams.WRAP_CONTENT)
}
