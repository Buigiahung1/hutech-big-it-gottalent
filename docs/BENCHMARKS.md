# AntiScam UTH V19 · Phương pháp và kết quả kiểm thử

[Trang chính](../README.md) · [Nhật ký nghiệm thu](PROJECT_HANDOFF.md) · [Cẩm nang thuyết trình](PITCH_AND_QA_HANDBOOK.md)

**Phạm vi.** Mốc QA31 là bản Android 1.9.0 (19) chạy trên Vivo V2116 với đủ gói mô hình. QA32 đổi kiểu chữ, không thay dữ liệu AI. Các bản có cùng versionCode không nhất thiết là cùng APK. Dùng SHA-256 ở cuối tài liệu để phân biệt. Bảng tốc độ và kết quả URL dưới đây **không phải lần đo mới sau khi đổi nguồn OTA**.

## 1. Thời gian chạy trên Vivo V2116

[Đoạn đo trên Android](../zalo-app/src/debug/java/com/uth/smsguard/Field16Receiver.kt) dùng đồng hồ đơn điệu `elapsedRealtimeNanos()`. Mỗi đợt ghi riêng lần gọi đầu, chạy 5 lượt làm nóng rồi đo 50 lượt. Các cột thời gian tính bằng **ms**; PSS lấy bằng `Debug.getPss()` sau mỗi tác vụ, tính bằng **KiB**.

| Đợt | Tác vụ | Lần đầu | Trung bình | p50 | p95 | p99 | PSS sau |
|---:|---|---:|---:|---:|---:|---:|---:|
| 1 | URL | 120,228307 | 0,384933 | 0,356539 | 0,589231 | 0,632384 | 64687 |
| 1 | QR | 32,167384 | 2,783183 | 2,788308 | 2,834385 | 2,920077 | 70035 |
| 1 | Bloom | 0,607 | 0,037598 | 0,034153 | 0,047077 | 0,148077 | 70063 |
| 1 | Text | 26,357923 | 4,342041 | 4,274154 | 4,847308 | 5,112308 | 81302 |
| 2 | URL | 1,198693 | 0,619392 | 0,621154 | 0,818154 | 1,276384 | 81078 |
| 2 | QR | 3,327692 | 3,362164 | 3,295154 | 3,812616 | 3,989231 | 82318 |
| 2 | Bloom | 0,345769 | 0,05909 | 0,037846 | 0,136 | 0,171077 | 82350 |
| 2 | Text | 5,939462 | 5,327621 | 5,243693 | 6,955077 | 8,364 | 80990 |
| 3 | URL | 1,729 | 0,650803 | 0,63177 | 0,809308 | 0,936384 | 80527 |
| 3 | QR | 4,533846 | 2,86512 | 2,790077 | 3,374462 | 3,410154 | 81767 |
| 3 | Bloom | 0,295616 | 0,038289 | 0,033462 | 0,049231 | 0,206077 | 81799 |
| 3 | Text | 4,427923 | 3,82026 | 3,738769 | 4,291384 | 4,419615 | 87407 |

- Thời gian sau làm nóng là trung bình của ba giá trị trung bình có cùng cỡ mẫu. Ví dụ, YOLO: (2,783183 + 3,362164 + 2,865120) / 3 = **3,003489 ms**. Không gộp lần gọi đầu vào giá trị này.
- p50, p95 và p99 là quan sát thứ 25, 48 và 50 sau sắp xếp trong từng đợt. Cột p95 ở trang chính là giá trị lớn nhất của ba p95, **không phải** p95 tính trên 150 quan sát gộp. Ở cỡ mẫu 50, p99 trùng với giá trị lớn nhất.
- URL dùng tên miền thử nghiệm dành riêng `example.invalid`; QR dùng ảnh xám 128 × 128 đã chuẩn bị; Bloom tra tên miền và đường dẫn không khớp khi bộ lọc đã nạp. Text là quyết định trên một văn bản cố định. Không tính thời gian chờ Android, đọc tệp ảnh, vẽ giao diện hay gửi thông báo. Không cộng bốn thời gian này thành độ trễ đầu cuối.
- Giá trị PSS sau đo cao nhất là **87.407 KiB / 1.024 = 85,36 MiB**. Đây là các mốc lấy mẫu của toàn tiến trình chứ không phải bộ nhớ riêng của một mô hình hay mức đỉnh liên tục.

### Cách đo lại trên máy thử được phép

Chỉ áp dụng cho bản **field debug** có đầy đủ gói model, dữ liệu và ảnh thử tương ứng. Kiểm tra đúng thiết bị, package, chứng thư, hash APK và phiên bản bộ lọc trước khi đo. Mở ứng dụng và giữ điều kiện máy ổn định. Thay `SERIAL` bằng thiết bị thử của mình.

```powershell
adb -s SERIAL shell am broadcast -a uth.FIELD16_BENCH -n com.uth.smsguard.zaloprotect.field.debug/com.uth.smsguard.Field16Receiver --receiver-foreground
adb -s SERIAL logcat -d -v epoch -s UthField16:I '*:S'
```

Đọc riêng các dòng mới của lần đo, gồm phiên bản dữ liệu, bốn dòng `model=… n=50` và `benchmark complete`. Lặp ba đợt, không xóa log máy. Lệnh broadcast được Android chấp nhận chưa đồng nghĩa benchmark đã chạy. Đừng công khai log thiết bị thô. Bản công khai thiếu gói field không phải cấu hình để đối chiếu các số đo này.

## 2. Phân loại URL trên tập phát triển

Phép đo này diễn ra **riêng** với benchmark trên điện thoại. Cùng 81 trường hợp mang nhãn phishing và 135 đối chứng Tranco. Không hiệu chỉnh trên Golden Test.

| Cấu hình | TP | FP | FN | TN | Precision | Recall | F1 | FPR |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| V19 tắt Bloom | 30 | 4 | 51 | 131 | 88,24% | 37,04% | 52,17% | 2,96% |
| V19 có Bloom | 68 | 6 | 13 | 129 | 91,89% | 83,95% | **87,74%** | 4,44% |
| Phân tích bổ sung: có Bloom, không tính 65 mẫu trùng trực tiếp | 3 | 6 | 13 | 129 | 33,33% | 18,75% | 24,00% | 4,44% |

Kiểm tra số học: `F1 = 2TP / (2TP + FP + FN) = 136 / 155`; `FPR = FP / (FP + TN) = 6 / 135`. Mẫu đối chứng theo độ phổ biến không phải tập website đã được chứng nhận an toàn.

| Nguồn validation lịch sử | Không Bloom | Có Bloom | Nhận xét |
|---|---:|---:|---|
| Phishing.Database, 65 mẫu dương | 27 TP | 65 TP | Cả 65 mẫu trùng chỉ báo; 38 phát hiện tăng thêm đều ở nhóm này. |
| OpenPhish, 16 mẫu dương | 3 TP | 3 TP | Chỉ báo không cải thiện nhóm này. Nguồn đánh giá cũ, không phải nguồn của workflow phát hành. |
| Tranco, 135 mẫu đối chứng | 4 FP | 6 FP | Thêm hai báo nhầm do va chạm Bloom. |

**Diễn giải:** danh sách chỉ báo giúp nhận diện nhiều đích đã biết. Chưa chứng minh được hiệu quả trên chiến dịch mới. Phân tích bỏ 65 mẫu trùng phơi bày mức phụ thuộc này; không phải thay đổi tập gốc để tối ưu. Cần đánh giá tiếp trên dữ liệu đến sau mốc đóng băng chỉ báo, tách cả nguồn lẫn miền. Mục tiêu Recall > 90% và FPR < 3% chưa đạt đồng thời.

## 3. Kiểm tra rò rỉ dữ liệu

Đợt nghiên cứu `20261226T160414674517Z`, seed `42017`, **khác** với đợt 216 URL nêu trên. [Bộ chặn giao thoa](../ai_pipeline/2_leakage_guard.py) xét cả ba cặp train/validation, train/Golden và validation/Golden trước khi huấn luyện. Dữ liệu gốc và trọng số riêng không được đưa lên GitHub.

| Phân hoạch | Nhóm | QR | URL | Tổng |
|---|---:|---:|---:|---:|
| Train | 487 | 143 | 488 | 631 |
| Validation | 87 | 50 | 101 | 151 |
| Golden | 40 | 67 | 37 | 104 |

- Nhật ký chia tập ghi **0 giao thoa** theo các điều kiện chặn. Khi chuẩn bị hồ sơ công khai, kiểm lại SHA-256 hai manifest, hash tệp dữ liệu được khóa và giao giữa ID nhóm trên ba phân hoạch; không mở lại nhãn Golden để chọn ngưỡng.
- Đợt này chỉ huấn luyện QR. Các cửa sổ train/đánh giá lần lượt là **54/17**, **71/30**, **101/42** ảnh. Thứ tự xác định theo nhóm, không phải chuỗi thời gian. Không dùng augmentation hay replay trong đợt này. Tập URL ở lần chia này chỉ có mẫu dương; không thể tính FPR từ đó.
- Đợt học kết thúc với **mã 2**, không tự phê duyệt triển khai: thiếu SMS độc lập và QR chưa đạt các điều kiện chất lượng. Không dùng số giao thoa bằng 0 để suy ra mô hình đạt chuẩn. Những tập đã phục vụ đánh giá không còn là bằng chứng độc lập mới cho lần tối ưu tiếp theo.

## 4. Kiểm thử và dấu vân tay

QA31 và QA32 đều ghi nhận **183/183 Debug** và **180/180 Release** không lỗi, không bỏ qua; Lint sạch cả hai biến thể. Không cộng các biến thể thành 363 ca độc lập. Unit test không chứng minh quyền hệ điều hành, giao nhận Zalo hay đồng bộ OTA trên máy thật.

Các SHA-256 dưới đây định danh bằng chứng gốc lưu riêng, không phải liên kết tải dữ liệu. Bảng tổng hợp cho phép kiểm tra phép tính mà không công bố tin nhắn, URL gốc, đường dẫn máy hoặc mã nhận dạng thiết bị.

| Đối tượng | SHA-256 |
|---|---|
| APK QA31 | `dc00156b7dce9bd6066262695d5294cc93bf2bbd271a82fcd1ffaf4b52049f82` |
| APK QA32 | `b9968cb31f8368665f7538b4b19ad0d5917aeba6285a52920b1b85b4cc03b9f0` |
| Bảng 12 phép đo QA31 | `b23aa2636d6da928e87677673081e8df3d079b996f20363cc23ae435e062eaaf` |
| Chỉ số URL QA31 | `e9425dab69ab5a71a0d825ae671aeb893636acc75f44d5588331c58ae253532e` |
| Tệp validation dùng trong phép đo URL | `7504da4d2b97b8aaa43606e68c2162d984b0624768d19b718ca5869626de7ccb` |
| Mô hình tên miền ONNX | `f059299617cc32af7f44dfd033409821ed1683c85412f16d52d7c7e8f2b641a9` |
| TFLite QR | `e507b35495cdeaf7e69264398a12e36486f1a11854cb0012bc07c49393c6e7c1` |
| Bloom QA31 · phiên bản 1798351439 | `a14e2cb558f3eaf886e6d3d951e2cdbbc723a6d45a8b7cfef86b88e9c413e7ae` |
| Báo cáo chia nhóm | `d60c8d779e83eb1fc8f1f7e28b0002a05fcf7d6d9701ce2c0afde3597682912c` |
| Manifest Golden QR | `5c72d238678235e4395b03ad319a4a4b988e920cc6f12dde721c5a828fb7ad0b` |
| Manifest Golden URL | `bad237dd62c80484e80d722c737b49fd3b6dfcda21a8f6ab452959c3d3ef188b` |

## Nghiệm thu QA33

APK thực địa **1.9.0 (19)** · SHA-256 `1e9d37caf59f286f68e5caa45dab7bf68487d9587a2e08800ab7f88f36404eda`. Không công bố khóa ký hoặc APK. Trong 15 tệp dữ liệu và mô hình so với QA32, chỉ nội dung manifest thay đổi. Không train hoặc chấm lại trên Golden Test.

| Môi trường | Phép kiểm | Kết quả |
|---|---|---|
| Mã công khai | Xuất cây Git sạch; tải ZXing và Tesseract4Android theo checksum, không nạp gói model riêng | Build Debug, Lint Debug sạch, 7/7 test Bloom và bảo mật |
| Máy phát triển, đủ tài nguyên riêng | Gradle 8.11.1, JDK 17, SDK 36 | Debug 183/183, Release 180/180; không bỏ qua, Lint sạch cả hai. Vẫn có cảnh báo trình biên dịch Kotlin |
| GitHub Actions | [Lần 1](https://github.com/Buigiahung1/hutech-big-it-gottalent/actions/runs/52079401610) và [lần 2](https://github.com/Buigiahung1/hutech-big-it-gottalent/actions/runs/52079906398) | Đều thành công. HTTP 200 và SHA-256 khớp sau khi bộ nhớ đệm Raw làm mới |
| Vivo V2116, Android 13 | Cập nhật đúng gói debug, kiểm chứng chứng thư APK v2 và SHA-256 sau cài. Bấm “Kiểm tra cập nhật ngay” khi cùng SHA | “Đã có bản mới nhất”. Không ghi đè tệp đồng nhất |
| AVD Android 15, APK thực địa | Đồng bộ thực với GitHub, khác SHA; khởi động lại tiến trình | “Cập nhật thành công”, SHA đúng, lần sau “Đã có bản mới nhất”. Test riêng: phát hiện hỏng tệp và dùng lại bản đi kèm |

### Tái kiểm tra đường truyền OTA

Kiểm tra riêng hai tệp từ GitHub, không mở liên kết trong các nguồn đầu vào. Đoạn PowerShell sau dùng tệp tạm riêng, không ghi vào ứng dụng.

```powershell
$base = 'https://raw.githubusercontent.com/Buigiahung1/hutech-big-it-gottalent/threat-feed-v19'
$file = [System.IO.Path]::GetTempFileName()
try {
    $manifest = Invoke-RestMethod "$base/threat_manifest.json"
    Invoke-WebRequest "$base/threat_bloom.bin" -OutFile $file -UseBasicParsing
    $hash = (Get-FileHash $file -Algorithm SHA256).Hash
    $size = (Get-Item $file).Length
    if ($hash -ne $manifest.sha256 -or $size -ne $manifest.byte_count -or $size -ne 499200) {
        throw 'Không sử dụng tệp: dữ liệu chưa đồng nhất'
    }
    $manifest | Select-Object version, timestamp, entry_count, sha256
} finally {
    Remove-Item -LiteralPath $file
}
```

Bản [đóng băng để đối chiếu](https://github.com/Buigiahung1/hutech-big-it-gottalent/tree/ebeed69c019edc3e05da6bf05abda467fb47553e) có SHA-256 `6856690d7e578fef0765d0f0cdca0d424f3235f9369523db0d8946f1d7384a96`. Cùng đầu vào, 822 khóa đường dẫn đã được bao phủ bởi đúng máy chủ được loại bỏ: 407.942 → 407.120 khóa, vẫn bao phủ toàn bộ khóa cũ theo quy tắc tra cứu host trước. Không mở rộng sang miền con. Lần chạy tiếp theo có thể khác; đối chiếu SHA trong manifest cùng đợt. HTTP 200 không đủ để xác nhận phiên bản. Nếu hai tệp cập nhật lệch thời điểm do cache, giữ bản cũ và thử lại sau.
