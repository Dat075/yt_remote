# Remote Control (YouTube Remote)

Ứng dụng Android viết bằng Kotlin & Jetpack Compose cho phép **điều khiển phát YouTube, media, âm lượng và màn hình thiết bị Android từ xa** trong cùng mạng Wi-Fi nội bộ — hỗ trợ điều khiển giữa **hai điện thoại Android** hoặc từ **trình duyệt trên máy tính (Web Remote)**.

<!-- LATEST_RELEASE_START -->
## Phiên bản mới nhất

- **Version**: `v1.2` (`versionCode = 3`)
- **APK Release**: [update/app-release.apk](update/app-release.apk) (`2.87 MB`)
- **Thay đổi**: 1.2: Hỗ trợ mở và tự chuyển bài danh sách kết hợp (YouTube Mix/Playlist); chọn số lần lặp clip (1-99) và tự động tăng version khi build.
<!-- LATEST_RELEASE_END -->

---

## Tính năng chính

- **Phát hiện thiết bị tự động trong mạng LAN (UDP Broadcast)**
  - Tự động quét và phát hiện các thiết bị Android đang chạy ứng dụng trong cùng mạng Wi-Fi qua cổng UDP `8766`.
  - Ghép đôi nhanh chóng và hiển thị trạng thái kết nối trực tiếp trên giao diện.
- **Web Remote trên trình duyệt (PC / thiết bị khác)**
  - Tích hợp sẵn HTTP server (`NanoHTTPD`) trong Foreground Service tại cổng mặc định `8765` (tự chuyển sang `8768`, `8769`, `8770`, `8888` hoặc cổng trống nếu bị chiếm).
  - Mở địa chỉ `http://<IP-nội-bộ>:<cổng>` trên trình duyệt cùng Wi-Fi để điều khiển mà không cần cài thêm phần mềm trên máy tính.
- **Điều khiển YouTube & Media**
  - Dán link YouTube (`youtu.be/...`, `?v=...`, `/shorts/...`, `/embed/...`, Video ID 11 ký tự) hoặc **link danh sách kết hợp / danh sách phát** (ví dụ `watch?v=...&list=RD...&start_radio=1`, `playlist?list=...`), tự động tra cứu tiêu đề và danh sách bài hát trong Mix.
  - Khi dán link **danh sách kết hợp (Mix)**, ứng dụng hiển thị toàn bộ danh sách bài để chọn phát trực tiếp từng bài và có tùy chọn **Tự chuyển bài theo danh sách** (tự động phát lần lượt từng bài ngay cả khi app YouTube không tự nạp hàng đợi `RD`).
  - Chọn **số lần lặp lại clip / danh sách** bằng nút `+` / `-` (mặc định `1` lần, tối đa `99` lần) trên cả app Android và Web Remote; hỗ trợ **Dừng lặp / danh sách** bất kỳ lúc nào. Máy nhận tự lấy thời lượng video (`approxDurationMs` / `lengthSeconds`) để hẹn giờ phát lại từ đầu (`t=0s`).
  - Gửi video sang máy phát để tự động bật màn hình và mở bằng ứng dụng mặc định trên thiết bị nhận (YouTube, ReVanced, trình duyệt...).
  - Điều khiển phát: **Trước**, **Phát / Tạm dừng**, **Tiếp** (qua `AudioManager.dispatchMediaKeyEvent`).
  - Chọn nhanh mức âm lượng nhạc (`STREAM_MUSIC`): `75%`, `80%`, `85%`, `90%`, `100%`.
- **Điều khiển hệ thống từ xa**
  - **Home**: Đánh thức màn hình và đưa ứng dụng về màn hình chính.
  - **Tắt màn hình**: Khóa màn hình thiết bị từ xa thông qua `DevicePolicyManager`.
- **Tự động cập nhật APK qua GitHub Raw**
  - Khi mở app, tự động kiểm tra phiên bản mới từ `update/version.json` trên GitHub.
  - Hỗ trợ tải APK ngay trong app (hiển thị tiến trình tải), kiểm tra `packageName` hợp lệ và mở trình cài đặt nội bộ qua `FileProvider`.

---

## Công nghệ sử dụng

- **Ngôn ngữ & Build**: Kotlin `1.9.22`, Android Gradle Plugin `8.2.2`, Gradle `8.5`, JDK 17
- **SDK**: `minSdk = 29` (Android 10+), `targetSdk = 34`, `compileSdk = 34`
- **UI**: Jetpack Compose + Material 3 (Compose BOM `2024.02.00`)
- **Mạng & Server**:
  - [NanoHTTPD](https://github.com/NanoHttpd/nanohttpd) `2.3.1` — Web Remote server & HTTP API
  - [OkHttp](https://square.github.io/okhttp/) `4.12.0` — HTTP client, YouTube oEmbed & tải bản cập nhật APK
  - Java `ServerSocket` / `DatagramSocket` — TCP command server & UDP broadcast discovery

---

## Cấu trúc thư mục

```text
.
├── .github/workflows/
│   └── build-apk.yml                 # GitHub Actions tự động build Debug APK
├── app/
│   ├── build.gradle.kts              # Cấu hình build, dependencies, R8 release shrink
│   └── src/main/
│       ├── AndroidManifest.xml       # Khai báo quyền, Service, DeviceAdmin, FileProvider
│       └── java/com/yourname/remotecontrol/
│           ├── MainActivity.kt       # Entry point, xin quyền, dialog cập nhật, điều hướng UI
│           ├── model/
│           │   └── Device.kt         # Data model thiết bị trong mạng Wi-Fi
│           ├── service/
│           │   ├── RemoteControlService.kt  # Foreground Service (HTTP + TCP + UDP Discovery)
│           │   ├── CommandClient.kt         # Client gửi lệnh HTTP (/ping, /pair) & TCP
│           │   ├── WebRemotePage.kt         # Giao diện HTML/CSS/JS nhúng cho Web Remote
│           │   ├── YouTubeHelper.kt         # Tách Video ID, lấy tiêu đề/thời lượng & URL phát lại
│           │   └── ScreenOffReceiver.kt     # DeviceAdminReceiver hỗ trợ tắt màn hình
│           ├── ui/
│           │   ├── components/DeviceItem.kt
│           │   ├── screens/DeviceListScreen.kt
│           │   ├── screens/RemoteControlScreen.kt
│           │   └── theme/            # Color, Theme, Type (Dark carbon + YouTube Red)
│           ├── update/
│           │   └── AppUpdateManager.kt      # Kiểm tra version.json, tải & cài APK cập nhật
│           └── viewmodel/
│               └── DeviceViewModel.kt       # Quản lý state kết nối, lệnh và cập nhật
├── gradle/
│   └── libs.versions.toml            # Version catalog
├── update/
│   ├── app-release.apk               # File APK release dùng cho cơ chế tự cập nhật
│   ├── publish_update.ps1            # Script PowerShell bump version, build APK & cập nhật JSON
│   └── version.json                  # Metadata phiên bản mới nhất cho app kiểm tra
├── build_apk.bat                     # Script build nhanh trên Windows
└── publish_update.bat                # Launcher chạy update/publish_update.ps1
```

---

## Giao thức & API nội bộ

`RemoteControlService` vận hành đồng thời 3 kênh mạng:

| Kênh | Cổng mặc định | Mục đích |
| :--- | :--- | :--- |
| **UDP Broadcast** | `8766` | Quảng bá `deviceId`, `deviceName`, `port` mỗi 3 giây và tự dọn thiết bị quá 10 giây không phản hồi. |
| **TCP Socket** | `9091` | Nhận lệnh JSON theo từng dòng từ app Android khác (`YOUTUBE` với `youtubeUrl`/`repeatCount`/`autoPlaylist`, `CANCEL_REPEAT`, `PLAY_PAUSE`, `PAUSE_YOUTUBE`, `PREVIOUS`, `NEXT`, `OPEN_APP`, `VOLUME`, `LOCK_SCREEN`). |
| **HTTP (NanoHTTPD)** | `8765` | Phục vụ giao diện Web Remote và REST API cho trình duyệt / ghép đôi thiết bị. |

### Các endpoint HTTP chính

- `GET /`, `/index.html`: Trả về giao diện Web Remote (`WebRemotePage`).
- `GET /icon.png`, `/favicon.ico`: Trả về biểu tượng ứng dụng.
- `GET /ping`: Kiểm tra thiết bị đang hoạt động.
- `GET /api/status`: Trả về trạng thái, tên máy, IP nội bộ, cổng HTTP hiện tại, trạng thái lặp (`repeatCurrent`, `repeatTotal`) và trạng thái danh sách (`playlistTitle`, `trackCurrent`, `trackTotal`, `currentTrackTitle`).
- `GET /api/oembed?url=...`: Tra cứu tiêu đề video hoặc danh sách kết hợp/playlist YouTube (`isPlaylist`, `playlistId`, `playlistTitle`, `tracks`).
- `POST /pair?name=...`: Thông báo ghép đôi từ thiết bị khác.
- `POST /player/load`: Mở link YouTube (`url`, `repeatCount` từ `1`–`99` mặc định `1`, và `autoPlaylist` mặc định `true` qua query hoặc JSON body).
- `POST /player/cancel-repeat`: Dừng chu trình phát lặp lại hoặc tự chuyển bài theo danh sách hiện tại.
- `POST /player/play-pause`, `/player/previous`, `/player/next`: Gửi phím điều khiển media.
- `POST /player/volume`: Đặt âm lượng (`volume` từ `0` đến `100`).
- `POST /api/open-app`: Đánh thức màn hình và mở ứng dụng về màn hình chính.
- `POST /api/lock-screen`: Tắt/khóa màn hình thiết bị.

---

## Hướng dẫn sử dụng nhanh

1. **Kết nối Wi-Fi**: Đảm bảo điện thoại phát và thiết bị điều khiển (điện thoại thứ hai hoặc máy tính) dùng chung mạng Wi-Fi.
2. **Cấp quyền cần thiết** (trên máy phát):
   - *Hiển thị trên ứng dụng khác* để nút **Home** và tự động mở YouTube hoạt động ổn định.
   - *Quản trị thiết bị (Device Admin)* nếu muốn dùng nút **Tắt màn hình**.
3. **Chọn cách điều khiển**:
   - **Từ trình duyệt PC**: Mở URL hiển thị trên thẻ *Web Remote* (dạng `http://<IP>:<cổng>`).
   - **Từ điện thoại Android khác**: Mở app trên cả hai máy, chọn thiết bị xuất hiện trong danh sách để ghép đôi.
4. **Phát video, danh sách kết hợp (Mix) & lặp lại clip**:
   - Dán link YouTube đơn lẻ hoặc link danh sách kết hợp/playlist (ví dụ `https://www.youtube.com/watch?v=...&list=RD...&start_radio=1`) vào ô nhập.
   - Nếu là Mix/Playlist, giao diện hiển thị tên danh sách, các bài hát bên trong (có thể bấm trực tiếp vào từng bài để phát ngay) và công tắc **Tự chuyển bài theo danh sách**.
   - Dùng nút `-` / `+` ở mục **Số lần lặp** để chọn số lượt phát (`1` mặc định, tối đa `99`).
   - Nhấn **Gửi đến máy phát** (có thể nhấn **Dừng** / **Dừng lặp / danh sách** bất kỳ lúc nào nếu muốn hủy các bài hoặc lượt lặp còn lại).

---

## Quyền Android cần thiết

Các quyền được khai báo trong [AndroidManifest.xml](app/src/main/AndroidManifest.xml):

- **Mạng**: `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE` — chạy server nội bộ, UDP discovery và kiểm tra cập nhật.
- **Chạy nền & đánh thức thiết bị**: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS`, `USE_FULL_SCREEN_INTENT`, `WAKE_LOCK`.
- **Hiển thị trên ứng dụng khác (`SYSTEM_ALERT_WINDOW`)**: Hỗ trợ mở app/YouTube khi thiết bị đang ở ứng dụng khác.
- **Quản trị thiết bị (`BIND_DEVICE_ADMIN`)**: Cần kích hoạt để sử dụng nút **Tắt màn hình** từ xa.
- **Cài đặt gói (`REQUEST_INSTALL_PACKAGES`)**: Cho phép mở trình cài đặt APK khi tự cập nhật phiên bản mới.

---

## Hướng dẫn Build

### Yêu cầu môi trường

- JDK 17
- Android SDK (API 34)
- Gradle 8.5 (đã có sẵn Gradle Wrapper `gradlew` / `gradlew.bat`)

### Build bằng dòng lệnh

Trên Windows (PowerShell / CMD):

```powershell
# Build bản Debug
.\gradlew.bat assembleDebug

# Build bản Release (đã bật R8 minify & shrink resources, ký bằng debug keystore)
.\gradlew.bat assembleRelease

# Build Release mà không tự động tăng version
.\gradlew.bat assembleRelease -PskipAutoVersionBump
```

Trên Linux / macOS:

```bash
./gradlew assembleDebug
./gradlew assembleRelease
./gradlew assembleRelease -PskipAutoVersionBump
```

File APK đầu ra:
- Debug: `app/build/outputs/apk/debug/app-debug.apk`
- Release: `app/build/outputs/apk/release/app-release.apk`

> **Tự động tăng phiên bản khi build**: Mỗi lần build `assembleDebug`, `assembleRelease` hoặc `bundle*` thành công, Gradle tự động tăng `versionCode` (`+1`) và `versionName` (tăng số cuối, ví dụ `1.1` → `1.2`) rồi lưu lại vào [app/build.gradle.kts](app/build.gradle.kts); riêng `assembleRelease` đồng thời đồng bộ [update/app-release.apk](update/app-release.apk), [update/version.json](update/version.json) và mục **Phiên bản mới nhất** trong [README.md](README.md). Có thể bỏ qua bằng `-PskipAutoVersionBump=true` (đã tích hợp sẵn trong [publish_update.ps1](update/publish_update.ps1)).

> Repo cũng có sẵn workflow CI tại [.github/workflows/build-apk.yml](.github/workflows/build-apk.yml) để tự động build Debug APK và tải lên artifact khi push/PR vào nhánh `main` hoặc `master`.

---

## Phát hành bản cập nhật mới (OTA qua GitHub Raw)

Để phát hành phiên bản mới cho các thiết bị đang cài đặt ứng dụng tự động tải về:

1. Chạy file `publish_update.bat` (hoặc chạy trực tiếp `update/publish_update.ps1`).
2. Nhập `versionCode` mới, `versionName` mới và ghi chú thay đổi (`changelog`).
3. Script sẽ tự động:
   - Cập nhật `versionCode` và `versionName` trong `app/build.gradle.kts`.
   - Chạy `gradlew.bat assembleRelease`.
   - Copy APK sang `update/app-release.apk`, ghi metadata mới vào `update/version.json` và cập nhật mục **Phiên bản mới nhất** trong `README.md`.
   - Hỏi xác nhận để `git add`, `git commit` và `git push` lên GitHub.

> **Lưu ý**: Nếu đổi repository GitHub, cần cập nhật lại URL `VERSION_JSON_URL` và `DEFAULT_APK_URL` trong [AppUpdateManager.kt](app/src/main/java/com/yourname/remotecontrol/update/AppUpdateManager.kt) cũng như `apkUrl` trong [publish_update.ps1](update/publish_update.ps1).
