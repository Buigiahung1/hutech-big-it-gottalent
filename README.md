# AntiScam UTH

**Kiểm tra tin nhắn, đường dẫn, mã QR và tệp đáng ngờ ngay trên Android.** Khi có dấu hiệu rủi ro, ứng dụng giải thích điều gì bất thường và gợi ý bước xác minh trước khi người dùng chuyển tiền, gửi mã OTP hay cài ứng dụng.

**V19 · 1.9.0 (19)** &nbsp;·&nbsp; Android 8.0+ &nbsp;·&nbsp; Kotlin &nbsp;·&nbsp; Bản nghiên cứu và trình diễn

[Quyền phân phối](docs/DISTRIBUTION.md) · [Cài đặt](#cài-đặt) · [Sử dụng](#sử-dụng) · [Số liệu và phương pháp](docs/BENCHMARKS.md) · [Cẩm nang phản biện](docs/PITCH_AND_QA_HANDBOOK.md) · [Nhật ký nghiệm thu](docs/PROJECT_HANDOFF.md)

> **Phân tích 100% trên thiết bị, dùng được khi mất mạng.** Không cần máy chủ suy luận, API trả phí hay tài khoản Zalo để đăng nhập AntiScam. Cập nhật chỉ báo, lấy tin từ Bộ Công an và mở bài gốc cần Internet. Việc nhận tin Zalo vẫn phụ thuộc vào kết nối của Zalo và cách Android phân phối thông báo.

**Nghiệm thu 27/12/2026 · QA33.** Bản công khai build được khi không có tài nguyên riêng. Bản cài Vivo giữ nguyên hai model thực địa. [Bảng nghiệm thu](docs/BENCHMARKS.md#nghiệm-thu-qa33) phân biệt kiểm thử trên mã công khai, máy ảo và điện thoại thật.

## Kiến trúc

```mermaid
flowchart TD
    Z["Thông báo Zalo được phép đọc"] --> Q["Lọc trùng và hàng đợi giới hạn"]
    Q --> T["Văn bản và ngữ cảnh phiên"]
    S["SMS hoặc nội dung được chia sẻ"] --> T
    I["Ảnh hoặc tệp có quyền truy cập"] --> R["Đọc QR, định vị vùng bằng YOLO khi cần"]
    I --> A["Phân tích tĩnh APK: Manifest và DEX"]
    R --> U["Kiểm tra URL cục bộ"]
    T --> U
    T --> N["Quy tắc ngữ cảnh và tín hiệu spam"]
    U --> B["Cấu trúc URL và Bloom Filter"]
    B -->|"Khi cần và có model"| M["Transformer tên miền"]
    B --> F["Kết hợp tín hiệu rủi ro"]
    M --> F
    N --> F
    A --> F
    F --> C["Cảnh báo, giải thích và cách xác minh"]
    W["Giám sát quyền và cửa sổ phủ"] --> C
    C --> E["Báo cáo theo yêu cầu: MITRE ATT&CK và SHA-256"]
    G["GitHub Actions: chỉ báo công khai"] -->|"HTTPS, tùy chọn"| D["Kiểm phiên bản, kích thước và SHA-256"]
    D -->|"Ghi nguyên tử"| L["Bộ lọc cục bộ"]
    P["Dữ liệu đi kèm APK"] -->|"Dự phòng"| L
    L --> B
```

### Ứng dụng dựa vào đâu để cảnh báo?

**Screen Guard — hai chế độ màn hình:** Trong **Cài đặt → Bảo vệ**, bật hoặc tắt **Chống chụp & quay màn hình (Screen Guard)**. Mặc định bật `FLAG_SECURE` cho cửa sổ ứng dụng và hộp thoại; tắt để cho phép chụp, quay hoặc trình chiếu ứng dụng. Lựa chọn được lưu trên thiết bị và áp dụng ngay, không cần khởi động lại. Bật lại sau khi trình diễn nếu muốn bảo vệ nội dung; kết quả phụ thuộc khả năng của Android và thiết bị.

| Thành phần | Tín hiệu và giới hạn |
|---|---|
| [Hybrid AI](zalo-app/src/main/java/com/uth/smsguard/HybridSecurityEngine.kt) | Quy tắc nhận diện yêu cầu nhạy cảm kết hợp với tín hiệu mô hình khi có trọng số tương ứng. **Spam không đồng nghĩa lừa đảo.** URL được phân tích mà không truy cập trang đích. |
| [Bloom Filter](zalo-app/src/main/java/com/uth/smsguard/ThreatBloom.kt) | Tra tên miền hoặc đường dẫn cụ thể trước khi gọi mô hình URL. Bộ lọc dài **499.200 byte, dưới 500 KB**, dùng 7 vị trí bit. Có thể khớp nhầm; không khớp không bảo đảm an toàn. |
| [Ảnh và QR](zalo-app/src/main/java/com/uth/smsguard/QrScanner.kt) | Nếu không đọc được toàn ảnh, YOLO đề xuất vùng để thử giải mã. Khung phát hiện không phải nội dung QR, càng không phải kết luận QR lừa đảo. |
| [Phân tích APK](zalo-app/src/main/java/com/uth/smsguard/ApkForensicsAnalyzer.kt) | Đối chiếu quyền trong `AndroidManifest.xml` và chuỗi API trong bảng chuỗi `classes.dex`, kể cả nhiều tệp DEX. Không cài hay chạy tệp. Chuỗi xuất hiện không chứng minh API đã được gọi. |
| [Cảnh báo cửa sổ phủ](zalo-app/src/main/java/com/uth/smsguard/OverlayGuardService.kt) và [giám sát quyền](zalo-app/src/main/java/com/uth/smsguard/AntiTamperingWatchdog.kt) | Phát hiện tại thiết bị (HIDS): nhận biết dấu hiệu chồng cửa sổ trên ứng dụng nhạy cảm và thay đổi trạng thái bảo vệ. Chỉ thấy những cửa sổ Android cung cấp; không khẳng định đã có tapjacking hay đánh cắp OTP. |
| [Giải thích và bằng chứng](zalo-app/src/main/java/com/uth/smsguard/Evidence.kt) | XAI ở mức tín hiệu: quy tắc, điểm URL, ngưỡng, đối chiếu chỉ báo hoặc quyền APK. Ánh xạ MITRE ATT&CK for Mobile như [T1660 – Phishing](https://attack.mitre.org/techniques/T1660/) và [T1417.002 – GUI Input Capture](https://attack.mitre.org/techniques/T1417/002/). SHA-256 kiểm tra tính toàn vẹn báo cáo, không phải chữ ký số. |

## Dữ liệu và huấn luyện cuốn chiếu

| Nguồn nghiên cứu | Cách dùng |
|---|---|
| [Vietnamese SMS Dataset](https://huggingface.co/datasets/trannguyenthaituan/vietnamese_sms_dataset) · CC BY 4.0 | 2.991 tin đã xuất hiện trong lịch sử. Loại khỏi đợt học mới thay vì tính lại như dữ liệu độc lập. |
| [ZXing Blackbox](https://github.com/zxing/zxing/tree/9ffe6068c4d625d43d137f3dbac864336a472a02/core/src/test/resources/blackbox) · Apache-2.0 | Ảnh thực tế, nhóm theo nội dung mã. Kiểm tra nhãn âm độc lập; không suy ra “không có QR” chỉ vì OpenCV không đọc được. |
| [Phishing.Database](https://github.com/Phishing-Database/Phishing.Database) và [Tranco](https://tranco-list.eu/) | Phân biệt chỉ báo đã biết với tên miền phổ biến dùng làm đối chứng. Thứ hạng phổ biến không phải chứng nhận an toàn. Nguồn đánh giá lịch sử được tách khỏi nguồn phát hành OTA. |
| Zalo | Các tình huống có kiểm soát dùng để kiểm tra đường đi của thông báo. Không dùng tin cá nhân hoặc coi tin thử là tập hội thoại tự nhiên. |

1. **Chống trùng trước khi chia.** [Bộ kiểm tra dữ liệu](ai_pipeline/2_leakage_guard.py) so với lịch sử bằng MD5 và SHA-256, chuẩn hóa Unicode, kiểm tra tên miền và nhóm. Tin/URL có cosine similarity **> 0,90** trên bộ ba ký tự được xem là gần trùng. Với QR, kiểm tra pixel và pHash, khoảng cách Hamming ≤ 5. MD5 chỉ để tìm trùng, không dùng để xác thực bản cập nhật.
2. **Khóa tập đánh giá.** Lần đầu dành khoảng 20% nhóm mới cho Golden Test Set; chia các nhóm còn lại 85/15 cho train và validation. Dùng `GroupShuffleSplit` hoặc phân tầng trực tiếp trên ID nhóm khi đủ điều kiện. Khóa manifest bằng SHA-256 và dừng nếu phát hiện giao thoa. **Giao thoa ghi nhận = 0** trong lần chia 631 train / 151 validation / 104 Golden. Đây không phải tập 216 URL bên dưới.
3. **Học tiếp, không học từ lượt quét.** [Quy trình cuốn chiếu](ai_pipeline/real_cycle.py) bắt đầu từ trọng số đã có. Đợt QR có ba cửa sổ mở rộng theo nhóm, không giả định thứ tự thời gian. Chỉ đưa mẫu cũ đủ điều kiện vào train; không thêm dữ liệu tổng hợp vào validation hay Golden. Chọn cấu hình trên dữ liệu phát triển. Khi đã dùng một tập để quyết định cải tiến, phải thu thập tập độc lập mới để đánh giá lại.

## Kết quả đo trên Vivo V2116

Bản thử nghiệm V19 **QA31**, gói mô hình đầy đủ. Mỗi tác vụ chạy 3 đợt; mỗi đợt làm nóng 5 lần rồi đo 50 lần trên cùng đầu vào. Thời gian bên dưới **không phải** độ trễ từ lúc Zalo gửi tin đến khi người dùng thấy cảnh báo.

| Tác vụ trên máy thật | Trung bình sau làm nóng | p95 cao nhất trong 3 đợt |
|---|---:|---:|
| Transformer tên miền · ONNX | **0,552 ms** | 0,818 ms |
| YOLO định vị QR · TFLite | **3,003 ms** | 3,813 ms |
| Bloom Filter · truy vấn không khớp | **0,045 ms** | 0,136 ms |
| Quyết định trên văn bản thử | 4,497 ms | 6,955 ms |

**RAM:** PSS toàn tiến trình cao nhất ở các mốc sau đo là 87.407 KiB ≈ **85,4 MiB**. **Kiểm thử QA31 và QA32:** mỗi bản đạt **183/183 unit test Debug**, 180/180 Release; Lint không báo vấn đề ở cả hai biến thể.

**Đánh giá URL riêng biệt, không phải benchmark tốc độ trên điện thoại:** F1 **87,74%**, Recall 83,95%, FPR 4,44% trên 216 URL validation đã sử dụng. Có 65 mẫu trùng chỉ báo; khi loại các mẫu này khỏi phép phân tích bổ sung, Recall còn 3/16 và F1 còn 24,00%. Chưa thể suy ra độ chính xác đối với chiến dịch mới. [Ma trận nhầm lẫn, từng đợt đo và giới hạn](docs/BENCHMARKS.md).

## Cài đặt

### Dành cho người phát triển

Cần Git, JDK 17, Android SDK Platform 36, Build Tools 35.0.0 và Python 3.11. Đặt `ANDROID_HOME` hoặc khai báo `sdk.dir` trong `local.properties` chỉ trên máy cá nhân. Gradle Wrapper ghim phiên bản 8.11.1. Lần đầu chuẩn bị thư viện và đồng bộ Gradle cần mạng.

```powershell
git clone https://github.com/Buigiahung1/hutech-big-it-gottalent.git
cd hutech-big-it-gottalent
python scripts/fetch_scanner.py
.\gradlew.bat :app:assembleDebug :app:lintDebug
.\gradlew.bat :app:testDebugUnitTest --tests "*ThreatBloomTest" --tests "*Security19Test"
```

Trên macOS/Linux, dùng `python3` và `./gradlew`. Trong Android Studio, mở thư mục chứa [settings.gradle.kts](settings.gradle.kts), chọn Gradle JDK 17 và đồng bộ. Module `:app` trỏ tới [zalo-app](zalo-app/). APK sinh ra tại `zalo-app/build/outputs/apk/debug/app-debug.apk`.

- **Bản công khai:** [tải thư viện quét](scripts/fetch_scanner.py) và kiểm SHA-256 trước khi build. Kho mã không kèm dữ liệu từng tin, khóa ký, nhật ký thiết bị hay gói ONNX/TFLite thử nghiệm. Trong bản công khai, ảnh bài viết không tải được dùng nhận diện UTH.
- **Bản thử trên Vivo:** [cấu hình build](zalo-app/build.gradle.kts) nhận cùng lúc `url_host.onnx` và `qr_yolo.tflite` trong `zalo-app/src/debug/assets/`. Không trộn các bản trọng số. Chỉ dùng gói đầy đủ khi có quyền và đã xác minh nguồn. Các số đo AI trên đây không áp dụng mặc định cho bản clone.
- **Kiểm thử đầy đủ** khi đã có tài nguyên nghiên cứu phù hợp: `./gradlew :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintDebug :app:lintRelease`. Nếu thiếu dữ liệu, ghi nhận thiếu đầu vào; không xóa test để có kết quả đạt.

### Dành cho điện thoại Android

1. Dùng máy Android 8.0 trở lên. Chỉ nhận APK từ người phát hành tin cậy. Đối chiếu SHA-256 bằng `Get-FileHash .\app-debug.apk -Algorithm SHA256`; dùng `apksigner verify --print-certs app-debug.apk` để xác minh chữ ký với chứng thư đã biết.
2. Chép APK vào điện thoại, mở từ ứng dụng Tệp và xác nhận cài đặt. Nếu cần, chỉ cho phép nguồn cài đặt tin cậy trong lúc thực hiện rồi tắt lại. Đây là bản debug để thử nghiệm, không phải bản phân phối trên Google Play.
3. Với ADB, chạy `adb devices -l` và chọn đúng máy. Cài lần đầu bằng `adb -s SERIAL install app-debug.apk`. Chỉ dùng `adb -s SERIAL install -r app-debug.apk` để cập nhật bản `com.uth.smsguard.zaloprotect.field.debug` cùng chữ ký, phiên bản tương thích. Khóa debug của máy khác có thể không khớp. **Không gỡ ứng dụng hay xóa dữ liệu để ép cài.**

## Sử dụng

1. **Đăng ký cục bộ** bằng bí danh và mật khẩu riêng. Cất mã khôi phục ở nơi an toàn; không dùng mật khẩu Zalo.
2. **Zalo → Bật bảo vệ.** Đọc giải thích, tự quyết định cấp quyền đọc thông báo và cho phép cảnh báo. Nếu không nhận tin, kiểm tra ba bộ đếm **Đã nhận → Đọc được → Đã xét**. Tin không có thông báo hoặc bị ẩn nội dung không thể được phân loại đầy đủ.
3. **SMS → Kiểm tra nguy cơ.** Dán nội dung đã bỏ thông tin riêng tư. Ví dụ đối chứng: “Chiều nay nhóm mình học ở thư viện nhé”. Ví dụ rủi ro: “Gửi mã OTP cho mình để xác minh tài khoản”. Đây là mẫu thử, không nhập OTP thật.
4. **Zalo → Kiểm tra ảnh, QR hoặc tệp.** Chọn tệp cần kiểm tra, không cài APK đáng ngờ. Với cảnh báo đỏ, dừng thao tác và gọi lại qua số đã biết. Màu vàng cần xác minh; màu xanh chỉ có nghĩa là chưa đủ dấu hiệu. Xem chi tiết trước khi tự chọn xuất báo cáo.
5. **Cài đặt → Bảo vệ thiết bị.** Có thể bật riêng cảnh báo cửa sổ phủ. Tính năng này cần đồng ý và quyền Trợ năng; không bắt buộc cho việc kiểm tra thủ công.

### Cập nhật chỉ báo từ GitHub xuống thiết bị

[GitHub Actions](.github/workflows/daily_threat_sync.yml) được cấu hình chạy mỗi 6 giờ hoặc theo yêu cầu. Nguồn trực tiếp duy nhất là [Phishing.Database](https://github.com/Phishing-Database/Phishing.Database#license). Xem [thông tin nguồn và SHA-256](zalo-app/src/main/assets/threat_manifest.json) và [giấy phép nguồn](zalo-app/src/main/assets/threat_license.txt) đi kèm APK. Danh sách tổng hợp không chứng minh nguồn gốc của từng chỉ báo.

Dữ liệu OTA công khai: [manifest](https://raw.githubusercontent.com/Buigiahung1/hutech-big-it-gottalent/threat-feed-v19/threat_manifest.json) · [bộ lọc](https://raw.githubusercontent.com/Buigiahung1/hutech-big-it-gottalent/threat-feed-v19/threat_bloom.bin) · [các lần chạy](https://github.com/Buigiahung1/hutech-big-it-gottalent/actions/workflows/daily_threat_sync.yml).

- **Thủ công:** mở tab Zalo → **Kiểm tra cập nhật ngay**. “Cập nhật thành công” xác nhận bản mới đã được ghi. “Đã có bản mới nhất” nghĩa là nội dung trùng khớp, không cần tải lại tệp nhị phân.
- **Tự động:** chọn **Cài đặt → Bảo vệ thiết bị → Cập nhật nguy cơ mỗi 12 giờ**. Mặc định tắt. Android chỉ lên lịch khi có mạng và pin không yếu; thời điểm thực tế do hệ điều hành quyết định.
- [ThreatSyncWorker](zalo-app/src/main/java/com/uth/smsguard/ThreatSyncWorker.kt) đọc manifest trên nhánh `threat-feed-v19`, kiểm tra phiên bản, kích thước, SHA-256 và cấu trúc rồi mới ghi nguyên tử. Nếu lỗi, dùng bản hợp lệ gần nhất hoặc bản trong APK. Không gửi đường dẫn đang kiểm tra lên GitHub. **OTA thay chỉ báo, không thay model hay mã thực thi.**

## Hướng phát triển

- Đánh giá trên chiến dịch mới hơn mốc đóng băng danh sách, tách nguồn và miền; công bố riêng kết quả với URL chưa biết và tỷ lệ cảnh báo nhầm.
- Đo tỷ lệ nhận thông báo, khả năng phân loại và độ trễ toàn luồng riêng biệt trên nhiều phiên bản Android, kể cả lúc khóa màn hình và tiết kiệm pin.
- Bổ sung chữ ký số độc lập cho manifest OTA. SHA-256 đơn thuần không bảo vệ khi cả tệp và manifest cùng bị thay thế.
