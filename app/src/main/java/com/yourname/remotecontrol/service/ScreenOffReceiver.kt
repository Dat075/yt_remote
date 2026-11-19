package com.yourname.remotecontrol.service

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Device Admin Receiver để hỗ trợ chức năng tắt màn hình từ xa.
 * Chỉ sử dụng chính sách force-lock.
 */
class ScreenOffReceiver : DeviceAdminReceiver() {

    companion object {
        private const val TAG = "ScreenOffReceiver"
    }

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        Log.d(TAG, "Device Admin enabled - screen lock feature ready")
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        Log.d(TAG, "Device Admin disabled")
    }
}