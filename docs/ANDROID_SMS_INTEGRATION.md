# Android-only: tích hợp model SMS

## Phạm vi

Bản làm việc dựa trên commit `8d151ba05c299886ecee6eb65a10a16e0bbf84e2`.
Giữ bố cục, điều hướng, quyền, tài khoản và bộ luật/H0 hiện có. Chỉ bổ sung
kết quả SMS nghiên cứu trong vùng kết quả kiểm tra SMS; không thay quyết định Zalo.
Không thêm backend, đồng bộ cảnh báo, cổng mạng, tài khoản đám mây hay dịch vụ trả phí.

Model phân biệt tin hợp lệ với nhãn gộp tin rác/lừa đảo, không xác minh người gửi.
Không có đặc trưng thì báo thiếu dữ kiện; lỗi asset thì báo chưa sẵn sàng.
Suy luận trên worker, giới hạn 4.096 ký tự UTF-16, che chữ số Unicode.

## Bảo toàn và phụ thuộc

- Gói ZIP nguồn giữ nguyên, SHA-256:
  `71621014066F29E54CB93E6D9037AD080E75F250BD2A0E00B3A1AC5991ADE112`.
- Năm asset H0/News được sao chép từ bản cũ, kiểm tra hash từng tệp, không sửa nguồn.
- Model Python và hai hồ sơ JSON chuyển nguyên byte vào `models/sms-original/`;
  thư mục này bị Git bỏ qua để tránh công khai model ngoài ý muốn.
- Bản gzip gốc được giữ trong `models/sms-original/sms_research.bin.gz`.
  Android dùng bản sao cùng byte tên `sms_research.model` trong assets.
  SHA-256 cả hai: `BC345A78A0B0DC72FBEB6C14A4A961395D017E10D7DB3BC6B468870B5E7A39DA`.
- Đổi phần mở rộng vì kiểm tra APK thực tế cho thấy `.gz` bị đóng gói thành `.bin`
  đã giải nén, làm code mở tên `.gz` thất bại. Có test kiểm tra tên, gzip header và
  hash của **asset trong APK**, không chỉ tệp nguồn.
- Hàm che số Python được tách sang [sms_preprocessing.py](../training/sms_preprocessing.py).
  Đánh giá/đối chiếu Java không còn nhập backend. Python chỉ dùng nghiên cứu offline,
  không cần để chạy app.
- Không thay khóa ký, dữ liệu điện thoại hay dữ liệu huấn luyện.

## Đã loại bỏ khỏi dự án

Sau khi rà phụ thuộc: thư mục web (HTML, HTTP server, JavaScript, trạng thái ghép),
requirements riêng web, test HTTP/đồng bộ, tài liệu chỉ hướng dẫn web, các lớp Android
ghép USB/consent và test tương ứng, nút ghép trong Cài đặt, các lời gọi gửi cảnh báo,
cấu hình ngoại lệ HTTP loopback. Manifest và ZaloListener trở lại nội dung của nhánh gốc.
Model không bị xóa cùng thư mục web. ZIP/staging đầu vào được giữ ngoài dự án để đối chiếu.

## Chạy kiểm chứng

JDK 17 và SDK theo README. Cấu hình `local.properties` trên máy, không đưa lên Git.

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintRelease
```

Nếu Kotlin daemon/cache của máy xung đột, chạy tuần tự với:

```powershell
.\gradlew.bat --no-daemon --max-workers=2 '-Pkotlin.compiler.execution.strategy=in-process' '-Pkotlin.incremental=false' :app:testDebugUnitTest :app:assembleDebug :app:lintRelease
```

Máy chuẩn bị có một mục PATH chứa dấu ngoặc kép thừa, gây `main class VS` khi
Gradle truyền `java.library.path` cho JVM test. [Verify-Android.ps1](../scripts/Verify-Android.ps1)
chuẩn hóa dấu quote **chỉ trong tiến trình**, chạy đủ các tác vụ trên rồi khôi phục PATH;
không sửa cấu hình Windows hoặc bỏ test. Có thể truyền `-GradleUserHome` và `-Offline`
để dùng cache có sẵn.

Trong môi trường Python riêng đã cài [requirements-sms.txt](../training/requirements-sms.txt):

```powershell
python static_test/verify_apk_model.py zalo-app/build/outputs/apk/debug/app-debug.apk zalo-app/src/main/assets
python training/validate_sms_candidate.py --train TRAIN.csv --validation VALIDATION.csv --out NEW_EXPERIMENT_DIR
```

Không chạy script đánh giá test lịch sử để lựa chọn tham số. Script validation chỉ
nhận train/validation, không nhận test; từ chối ghi đè kết quả.

## Kết quả validation đã chạy (không phải test độc lập)

Train: 2.090 dòng; validation: 447 dòng; group ID không giao nhau, không có trùng sau che số.
Baseline là model cùng kiến trúc **fit lại chỉ trên train này**, không phải phép đo
trước/sau trực tiếp của model ZIP vốn có nguồn train khác.

| Phép đo validation | Baseline raw train, -0.15 | Ứng viên masked train, -0.10 |
|---|---:|---:|
| TP / TN | 106 / 319 | 117 / 320 |
| FP / FN | 9 / 13 | 8 / 2 |
| Precision | 92,17% | 93,60% |
| Recall | 89,08% | 98,32% |
| F1 | 90,60% | 95,90% |

Ứng viên được giữ riêng, **chưa đưa vào APK**. Model ZIP/ngưỡng -0.15 vẫn giữ nguyên.
Không có tập test mới độc lập đã được xác nhận nguồn trong lượt này; không mở hoặc
chỉnh theo test. Kết quả chọn trên validation có thiên lệch lựa chọn, không chứng minh
độ chính xác trên Vivo/Zalo thật. Không tạo dữ liệu hoặc kết quả giả.

## Cài Vivo giữ dữ liệu

Trước cài phải xác minh thiết bị được ADB cấp quyền, applicationId, versionCode và
chứng thư APK so với bản đang cài. Chỉ `adb install -r` khi tương thích, không downgrade,
không gỡ app, không clear data. Không chạy DeviceCheck trên điện thoại cá nhân.
Nếu thiếu thiết bị/quyền hoặc khác chữ ký thì dừng bước cài; test JVM không thay cho Vivo.
