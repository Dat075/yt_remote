package com.yourname.remotecontrol.model

/**
 * Đại diện cho một thiết bị được phát hiện trong mạng WiFi.
 */
data class Device(
    val id: String,           // Định danh duy nhất (kết hợp name + host + port)
    val name: String,         // Tên thiết bị hiển thị
    val host: String,         // Địa chỉ IP
    val port: Int,            // Cổng HTTP server
    val isLocal: Boolean = false  // Có phải là thiết bị hiện tại không
) {
    val displayName: String
        get() = if (isLocal) "$name (Thiết bị này)" else name

    val baseUrl: String
        get() = "http://$host:$port"
}