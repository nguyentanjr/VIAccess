# VIAccess

Ứng dụng Android giúp người khiếm thị **đọc văn bản** và **tìm đồ vật quen thuộc** bằng camera điện thoại, phản hồi bằng giọng nói và rung, không cần nhìn màn hình.

## Tính năng
- **Đọc văn bản:** app nhắc căn camera (ánh sáng yếu, giữ yên máy, ảnh mờ, đưa máy ra xa, lệch trái / phải, lại gần). Khi chữ rõ và ổn định, máy rung ngắn rồi tự đọc.
- **Tìm vật:** chọn một trong 6 vật (cốc, chai, điện thoại, điều khiển, sách, ghế). Máy rung nhanh dần khi lại gần và nói hướng trái / giữa / phải.
- **Lệnh giọng nói:** "đọc chữ", "tìm" + tên vật, "dừng", "tiếp", "đọc lại", "quay lại". Mỗi lệnh đều có nút chạm tương ứng ở cuối màn hình.
- Mọi xử lý nhận diện chạy trên máy, không gửi ảnh đi đâu.

## Cài đặt và chạy chương trình

### Yêu cầu
- **Thiết bị chạy app:** Android 7.0 (API 24) trở lên, có camera, micro và bộ rung (khuyến nghị dùng điện thoại thật để kiểm thử camera, giọng nói và rung).
- **Môi trường build:**
  - **Android Studio** (khuyến nghị, đi kèm sẵn JDK và Android SDK) hoặc **Android SDK** (`compileSdk 34`) + **JDK 17** trở lên.
  - Kết nối Internet lần đầu để Gradle tải các thư viện phụ thuộc.

### Cách 1: Chạy bằng Android Studio
1. Clone repository về máy:
   ```bash
   git clone https://github.com/nguyentanjr/VIAccess.git
   ```
2. Mở **Android Studio** → **Open** → chọn thư mục `VIAccess` và chờ Gradle sync hoàn tất.
3. Bật **Tùy chọn nhà phát triển** và **Gỡ lỗi USB (USB Debugging)** trên điện thoại Android, sau đó cắm cáp USB vào máy tính (hoặc chọn một máy ảo Emulator).
4. Nhấn **Run ▶** (`Shift + F10`) để build, cài đặt và mở ứng dụng trên thiết bị.

### Cách 2: Build và chạy bằng dòng lệnh (Gradle CLI)
Trên Linux/macOS dùng `./gradlew`, trên Windows dùng `gradlew.bat`:

```bash
git clone https://github.com/nguyentanjr/VIAccess.git
cd VIAccess
./gradlew assembleDebug        # tạo file APK tại app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug         # cài lên thiết bị đang cắm USB (kiểm tra bằng: adb devices)
./gradlew test                 # chạy unit test
```

Mở ứng dụng từ dòng lệnh sau khi cài đặt:
```bash
adb shell am start -n org.tensorflow.lite.examples.shravan/.MainActivity
```

*(Hoặc copy file `app/build/outputs/apk/debug/app-debug.apk` vào điện thoại và cài trực tiếp.)*

### Cấu hình trên thiết bị Android
- Cho phép quyền **Camera** và **Micro** khi ứng dụng yêu cầu.
- Đảm bảo có **giọng đọc tiếng Việt** trong **Cài đặt → Chuyển văn bản thành giọng nói** (Google TTS → tải gói **Tiếng Việt**). Nếu thiếu, ứng dụng sẽ hiện hộp thoại hướng dẫn cài.
- Nhận lệnh giọng nói dùng dịch vụ nhận dạng của máy; có thể cần kết nối mạng. Khi mất mạng, ứng dụng sẽ thông báo và bạn vẫn có thể thao tác bằng các nút chạm.

## Sử dụng
1. Lần đầu mở app: làm theo hướng dẫn bằng giọng nói và cấp quyền.
2. Nói **"đọc chữ"** (hoặc chạm nút Đọc chữ), đưa camera về phía văn bản và làm theo lời nhắc. Nói **"dừng"** / **"tiếp"** / **"đọc lại"** khi đang nghe.
3. Nói **"tìm cốc"** (hoặc chạm nút Tìm rồi chọn vật), xoay máy chậm; nghe "Đã thấy cốc, bên trái" và đi theo rung.
4. Nói **"quay lại"** hoặc bấm nút Back để về màn chính; **"giúp đỡ"** để nghe danh sách lệnh.
 
## Cấu trúc chính
- `utils/FeedbackCoordinator.kt` – điều phối lời nói / rung chống quá tải
- `utils/FeedbackConfig.kt` – toàn bộ ngưỡng có thể hiệu chỉnh
- `utils/ImageQuality.kt`, `utils/MotionMonitor.kt`, `utils/AlignmentAdvisor.kt` – luật căn camera cho OCR
- `ui/screens/OCRScreen.kt`, `ui/screens/FindScreen.kt`, `ui/screens/MainScreen.kt`
