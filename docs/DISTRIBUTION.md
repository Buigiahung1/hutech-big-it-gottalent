# Phân phối mã nguồn V19

[Hướng dẫn build mới](../README.md#cài-đặt) · [Phạm vi dữ liệu](BENCHMARKS.md)

Đây là kho **mã nguồn công khai**; không phải một tuyên bố mọi tài nguyên đều mang giấy phép MIT. Khi tái sử dụng, kiểm tra quyền với từng chủ sở hữu. Các điều kiện sau áp dụng cho thành phần tương ứng, không tự động cấp phép cho toàn bộ dự án.

| Thành phần | Nguồn, quyền và thay đổi |
|---|---|
| Chỉ báo | [Phishing.Database](https://github.com/Phishing-Database/Phishing.Database#license), [MIT và ghi công](../zalo-app/src/main/assets/threat_license.txt). Chỉ dùng hai danh sách ACTIVE, lọc, chuẩn hóa và biên dịch thành Bloom, không phát hành URL thô. [Manifest](../zalo-app/src/main/assets/threat_manifest.json) ghi SHA-256 đầu vào và đầu ra. Nguồn tổng hợp không bảo đảm xuất xứ của từng dòng. Không dùng OpenPhish để tạo hay phát hành OTA. |
| SMS | Trần Nguyễn Thái Tuấn, Lê Hoàng Khang, Nguyễn Minh Tài, Nguyễn Văn Thắng, Mai Hoàng Đỉnh, [Vietnamese SMS Dataset](https://huggingface.co/datasets/trannguyenthaituan/vietnamese_sms_dataset), [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Chuẩn hóa, che thông tin và chuyển văn bản thành đặc trưng để huấn luyện phân biệt spam, không phát hành tin gốc. [Mã thử nghiệm](../training/sms_transformer.py). |
| QR | [Bộ định vị nhỏ tự huấn luyện](../training/qr_yolo.py), phân biệt với TFLite riêng dùng trên Vivo. Không kèm bộ ảnh huấn luyện hoặc checkpoint của nhà cung cấp. |
| Phông chữ | Be Vietnam Pro, [SIL OFL 1.1 và tác giả](../zalo-app/src/main/resources/licenses/BeVietnamPro-OFL.txt), từ [Google Fonts](https://github.com/google/fonts/tree/main/ofl/bevietnampro). |
| OCR và giải mã | [Tessdata Fast tiếng Việt, ZXing, Tesseract4Android và SHA-256](../zalo-app/licenses/OFFLINE_SCAN.md), [Apache 2.0](../zalo-app/licenses/Apache-2.0.txt). Thư viện JAR/AAR tải tại máy build bằng [script](../scripts/fetch_scanner.py). This software is based in part on the work of the Independent JPEG Group. |
| Tin tức | Nguồn: [Cổng Thông tin điện tử Bộ Công an](https://bocongan.gov.vn/). Không kèm hai ảnh báo chí trong Git. Logo do chủ dự án cung cấp là nhận diện ứng dụng, không phải chứng nhận của cơ quan nhà nước. |

Không phát hành APK thực địa, dữ liệu tin nhắn, bản ghi Zalo, khóa ký, tập validation/test, ảnh báo chí, trọng số ONNX/TFLite và tài nguyên nghiên cứu chưa xác minh quyền phân phối. Các mô tả OpenPhish trong lịch sử và mã nghiên cứu độc lập không phải nguồn phát hành của workflow. Quyền đọc một nguồn trên mạng không mặc nhiên là quyền sử dụng lại. Kiểm tra điều khoản hiện hành trước khi chạy thí nghiệm, sử dụng thương mại hoặc phân phối APK. Không tải model từ nguồn không tin cậy.

---

## Phụ lục lịch sử: bản R4 (không dùng để cài V19)



## Phạm vi bản clone

Nhánh R4 công khai chỉ chứa mã Android, test, rule, training code và số liệu tổng hợp. Các asset/model riêng tư và dữ liệu từng tin bị loại khỏi Git. Khi clone không có asset, app dùng đường xử lý rule-only; không được gọi đây là bản model đầy đủ.

## Build từ clone sạch

Yêu cầu: JDK 17, Android SDK Platform 36, Build Tools 35.0.0 và Gradle Wrapper 8.11.1. `ANDROID_HOME` hoặc `sdk.dir` trong `local.properties` phải trỏ tới SDK cục bộ; không commit `local.properties`.

```powershell
git clone --branch feature/antiscam-uth-r4 --single-branch https://github.com/Buigiahung1/d-n-HACKATHON-UTH-2026.git
cd d-n-HACKATHON-UTH-2026
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:lintRelease
```

APK debug nằm ở `zalo-app/build/outputs/apk/debug/app-debug.apk`. APK này được ký bằng debug key của máy build và chỉ dùng để thử nghiệm. `assembleRelease` hiện tạo APK unsigned; không dùng artifact đó để cài phân phối.

## Test

Test không cần tài nguyên riêng:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests '*AccountTest' --tests '*SessionBoundaryTest' --tests '*FeatureTest' --tests '*ContextTest' --tests '*DeliveryTest' --tests '*LiveCheckTest' --tests '*PreviewTest' --tests '*ProductTest' --tests '*VivoProbeTest'
```

Các test `CoverageTest`, `DecisionTest` và `FieldRegressionTest` cần `uth2_signals.txt`, `uth2_weights.txt`, `support12.txt`, `intent12.txt` trong `zalo-app/src/main/assets/`. Chỉ dùng chúng khi có quyền phân phối và hash đúng; không lấy từ bản sao riêng, không tải lại tự động, không bỏ qua test.

## Dependency và giấy phép

- App runtime trực tiếp dùng Kotlin stdlib 2.0.21; test dùng JUnit 4.13.2. Dependency runtime được Gradle resolve trong lần kiểm tra R4.
- AGP 8.9.1, Kotlin plugin 2.0.21, Gradle 8.11.1 là toolchain, không phải license của toàn bộ sản phẩm.
- `docs/Apache-2.0.txt` chỉ áp dụng cho nguồn được ghi nhận theo Apache-2.0. `adamtc/scam_dialogues` được tài liệu hóa là Apache-2.0 nhưng cần giữ attribution/NOTICE phù hợp trước phân phối.
- VNPhish được tài liệu hóa là CC BY-NC 4.0. Giấy phép phi thương mại không cho phép suy ra quyền phát hành thương mại; quyền sử dụng model/feature đã sinh ra từ nguồn này vẫn phải được xác nhận.
- News100 và nguồn tin công khai không tự cấp quyền tái phân phối. Nội dung/asset/model khác phải có provenance và license riêng.

Do các điều kiện trên, R4 hiện là bản thử nghiệm mã nguồn, chưa đủ điều kiện tạo GitHub Release hoặc phân phối APK như một bản phát hành. Không có keystore/upload key trong repo; không yêu cầu người dùng nhập token/API key vào app.

## Thiết bị đã ghi nhận

Checkpoint R4 ghi nhận AVD API 35 và Vivo V2116 Android 13 ở mức smoke test cập nhật/mở app/quyền. Chưa có bằng chứng nghiệm thu Zalo thật trên Vivo, Android 16, TalkBack, nền/khóa màn hình hoặc mọi kiến trúc/thiết bị. Bản clone chuẩn bị hiện tại không có thiết bị ADB hoạt động.

APK debug không chứa thư mục `lib/` native trong lần kiểm tra, nên không thấy giới hạn ABI native riêng trong artifact này. Đây không phải chứng nhận mọi CPU/SoC; cần kiểm tra cài đặt, quyền, chạy nền và hiển thị trên từng thiết bị mục tiêu.
