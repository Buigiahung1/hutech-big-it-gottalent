# AntiScam UTH — cập nhật hai mạng đang có

Chạy trong thư mục `project/ai_pipeline` trên laptop:

```powershell
python run_all.py
```

Lệnh tải dữ liệu thật, lọc, fine-tune từng nhánh đủ điều kiện, chỉ build APK và thay assets sau khi cả hai mạng vượt cổng kiểm tra. Không tự cài lên Vivo. Không gửi SMS, không mở URL trong feed, không đọc dữ liệu điện thoại, không đổi khóa ký. Trên máy đã cấu hình, `local.json` (không commit) chọn Python 3.11 của workspace, CPU PyTorch đã có và gói bổ sung trên D:. Không cần điền đường dẫn assets: `../settings.gradle.kts` định nghĩa `:app → zalo-app`, nên đích là `../zalo-app/src/main/assets/`. Nếu chuyển module, biến môi trường `ANDROID_ASSETS_DIR` nhận đường dẫn tuyệt đối trong cùng dự án. Không chạy build khác đồng thời với lúc thay pack.

- `python run_all.py --offline`: chỉ lấy cache đã kiểm SHA-256 và dữ liệu nhập tại máy.
- `python run_all.py --self-test`: kiểm tra nguồn đã tải, chống trùng, nhãn YOLO và cổng phát hành. Không train hay tạo dữ liệu tổng hợp. Các test cũ dùng fixture vẫn lưu riêng, không chạy trong quy trình thật.
- Máy mới: dùng môi trường riêng Python 3.11, chạy `python -m pip install -r requirements.txt`. Nếu chuyển máy không sao chép cấu hình đường dẫn cũ. Giữ cả dự án kèm kho dữ liệu và lịch sử chạy ở vị trí tương ứng; đường dẫn ảnh trong các lượt đã lưu là tuyệt đối. Chỉ bản Git không có đủ các tệp riêng tư. Không sửa `origin.json` để bỏ qua sai lệch.

## Chế độ tự động không cần khóa

Không cần tệp đầu vào để chạy. Dữ liệu công khai nằm riêng ở `data/public/` và `data/feeds/`. Không sinh mẫu mới, không replay ảnh tổng hợp. Dữ liệu mô phỏng cũ chỉ để phát hiện giao thoa.

- **SMS:** [Trần Nguyễn Thái Tuấn và cộng sự](https://huggingface.co/datasets/trannguyenthaituan/vietnamese_sms_dataset), CC BY 4.0. `public_sms.py` dùng datasets đọc CSV không thực thi mã từ Hub. Bản gốc 2.991 SMS trùng toàn bộ lịch sử khi chuẩn hóa CRLF thành LF: chỉ đối chiếu. Theo dõi revision cùng nhà phát hành, chỉ xét bản train mới có khai báo nguồn tự nhiên, sự đồng ý, ẩn danh, nhãn đúng nghĩa và giấy phép phù hợp. Không tự coi bài báo là SMS hợp lệ. Cần đánh giá lại hồ sơ khi điều kiện nguồn thay đổi.
- **QR:** [ZXing blackbox](https://github.com/zxing/zxing/tree/9ffe6068c4d625d43d137f3dbac864336a472a02/core/src/test/resources/blackbox), Apache-2.0, giấy phép ở `data/public/qr/LICENSE`. `public_qr.py` tải ZIP ghim SHA-256, chỉ đọc danh sách ảnh đã xem theo revision. Không lấy ảnh do trình tạo mã sinh ra. OpenCV QRCodeDetector.detect không mở đích. Đối chứng âm là ảnh EAN-13 đã xem. Ảnh qrcode-4/17 bị bỏ sót được đo khung thủ công, 4/13, 4/24, 4/26 hiệu chỉnh khung. Không suy ra âm từ detector miss. Lưu PNG xám 128×128 + txt YOLO (lớp 0 = QR, rỗng = âm đã xác minh). Nhóm theo hash payload. Bộ này thiên về giấy, áo, mã vạch sản phẩm, không đại diện cho mọi ảnh Zalo.
- **Tùy chọn:** nhập thêm dữ liệu được phép sử dụng vào `data/incoming/samples.jsonl`, mỗi dòng một đối tượng JSON. Không sao chép thông tin cá nhân hay mã OTP vào thư mục. Các cờ xác nhận bên dưới là khai báo của chủ dữ liệu, không phải chứng nhận độc lập.

| Trường | Giá trị |
|---|---|
| Chung | `group_id`: ID ẩn danh chung cho cùng nguồn gốc, hội thoại, chiến dịch, khung hình hay template. Giữ nguyên qua mọi đợt, kể cả khác loại. `source` và `license`: nguồn/phiên bản có thể kiểm chứng và căn cứ sử dụng. |
| Phê duyệt | `authorized`, `anonymized`, `verified_label` phải là boolean true, `synthetic` phải là false. Thiếu thông tin → từ chối. Không đánh dấu dữ liệu mô phỏng là thật. |
| SMS | `kind` = `sms`, `task` = `spam`, `text` không rỗng, tối đa 4096 đơn vị UTF-16, `label` = 0 (ham) hoặc 1 (spam). Không dùng nhãn lừa đảo thay spam. |
| QR | `kind` = `qr`, `image` là đường dẫn PNG/JPEG tương đối bên dưới `data/incoming/`, đúng hướng, ≤10 MiB và ≤12 triệu pixel. `boxes` = danh sách [cx,cy,w,h] chuẩn hóa 0..1 theo ảnh, tối đa 3 khung khác ô trên lưới 8×8. `[]` chỉ dùng khi đã xác minh ảnh không có QR. |

Cần đủ **nhóm độc lập** có cả hai lớp trong Train/Val/Golden. Nếu thiếu, bổ sung nhóm mới thay vì thay seed hoặc sửa test. Không bỏ ảnh khó hay tự gán nhãn. Thuật toán không thể tự phát hiện hết quan hệ chiến dịch không được khai báo. Các đầu vào tự khai phải được duyệt trước khi nhập. Không tự lấy ảnh từ album hay quét tin riêng tư.

## Nguồn và ranh giới an toàn

1. [OpenPhish Community](https://openphish.com/phishing_feeds.html): cache 12 giờ, chỉ nghiên cứu cá nhân phi thương mại theo [điều khoản](https://openphish.com/terms.html). Không phân phối lại feed hay dùng để bảo vệ khách hàng khi chưa có quyền.
2. Nếu không có URLHAUS_AUTH_KEY trong môi trường hoặc .env, dùng thêm [Phishing.Database](https://github.com/Phishing-Database/Phishing.Database), xác minh commit và giấy phép MIT, cache 1 giờ. Chọn tối đa 600 dòng theo hash từ ACTIVE1, không phải toàn bộ feed. Nếu đã cấu hình khóa thì dùng [URLhaus](https://urlhaus.abuse.ch/api/) recent.csv tối đa mỗi 5 phút, lỗi sẽ quay lại GitHub. Không ghi khóa vào log hoặc Git.
3. Không mở đích, không phân phối lại danh sách hoặc đưa feed vào APK. Chỉ ghi kết quả lọc URL, không dùng nhãn phishing/malware để dạy SMS hoặc dò QR. Giữ nguyên lịch sử UCI, PhishVN, 447 validation, các test cũ để chặn trùng, không biến thành test độc lập mới. 1.415 SMS train cũ đủ điều kiện replay, 1.536 ảnh QR train cũ là tổng hợp nên không replay.

## Pipeline và điều kiện ghi đè

- `inventory.py`: duyệt workspace (không đi theo symlink/junction), ghi tên tệp trong `runs/<UTC>/tree.txt`. Chọn đúng checkpoint qua hash đã kiểm toán, không chọn file mới nhất. Lưu bản bất biến của model, toàn bộ assets hiện tại và nguồn dữ liệu dùng cho hai model. Dùng `weights_only=True` cho state_dict của QR tự viết, không phải YOLO Ultralytics. Khôi phục UST1 theo thứ tự tham số và kiểm tra xuất lại trùng byte. Lần sau nạp đúng checkpoint của lượt được triển khai gần nhất, đối chiếu cả bộ INT8 đang dùng.
- `1_auto_data.py` và `real_cycle.py` xác minh nguồn, giấy phép, cờ synthetic=false, hash và nhãn. Không chạy augment. Mỗi đợt tải lại không đồng nghĩa có dữ liệu mới.
- `2_leakage_guard.py`: MD5, SHA-256, token, cosine trigram >0,90, domain theo PSL offline, pHash DCT và ảnh đảo sáng (Hamming ≤5). Nối nhóm liên thông, loại nhóm nhiễm trước chia. Chia riêng từng tác vụ theo ID nhóm (phân tầng cho nhóm thuần nhãn, GroupShuffleSplit cho nhóm hỗn hợp); khóa 20% nhóm, chia 85/15 phần còn lại, seed 42017 và 42018. Replay tối đa 1 cũ : 3 mới chỉ từ train thật. Đối chiếu lại trước khi train và chấm. Biên nhận ghi trước khi fit, không tự chạy lại sau gián đoạn. Giữ nguyên models/ledger, data/history, data/golden_test và runs.
- `3_continual_train.py` và `model_training.py`: warm-start, giữ thống kê BatchNorm. Chia train thành 4 khối theo nhóm, dùng 3 cửa sổ mở rộng, nối tiếp từ epoch tốt nhất mỗi bước rồi fit trên train đầy đủ và chọn epoch bằng validation ngoài. Đây không phải phân chia theo thời gian nếu không có timestamp tin cậy. CPU AdamW, 3 epoch/bước, SMS 2e-5, QR 5e-4. Chỉ chấm Golden sau khi đóng băng checkpoint; nếu dùng điểm để điều chỉnh cần holdout độc lập khác. Thiếu nhánh nào thì chỉ đánh giá nhánh khả thi, không công bố pack.
- `export_models.py`: ONNX opset 17, embedding INT8 và chiếu tuyến tính lượng tử động, attention/LayerNorm và logit còn float. `tokenizer.json` định danh đúng bộ mã hóa băm UTH 4096 mục, 48 token. QR LiteRT INT8 toàn phần, calibration chỉ từ train. `metrics_log.csv` ghi sau chấm hợp lệ; JSON lưu cả TP/TN/FP/FN và phân rã theo nguồn. QR đo hiện diện ảnh riêng với detection IoU≥0,5. Không chấm URL bằng OCR hay spam.
- `4_auto_deploy_android.py`: chỉ thay pack khi cả hai bản INT8 có F1 tăng, F1 và recall ≥0,95, FPR ≤0,03, không giảm precision/recall hay tăng FPR trên cả validation và golden; kiểm tra thêm QR exact-image. Không có điều kiện nới lỏng khi thiếu dữ liệu. Sao lưu bộ cũ theo giao dịch tại `models/backups`, thay nguyên tử **từng file**, kiểm tra hash, lưu `active.json`. Lỗi giữa chừng sẽ phục hồi ngay hoặc khi chạy lần tiếp theo; không ghi đè thay đổi ngoài luồng. Một bộ 3 file không phải một thao tác nguyên tử cấp thư mục. Khi phục hồi thủ công cần dùng cùng bản sao assets và hồ sơ checkpoint, không trộn tokenizer khác phiên bản.
- `android_build.py`: sau khi qua cổng, build bản sao Android với pack đã kiểm, chạy lintDebug và assembleDebug. SDK, Gradle và chỗ build tạm trên D: được cấu hình bằng local.json, dùng khóa debug cũ. Kiểm tra package, version 1.4.0 (14), signer v2, ABI arm64-v8a, hash và từng asset không nén. Kết quả trong `runs/<UTC>/app-debug.apk` và `apk.json`. Chỉ sau đó mới ghi assets dự án chính. Không tự cài, không can thiệp bản presentation.
- Android: thiếu cả pack thì chạy code gốc; thiếu một phần thì build lỗi. Khi đủ 3 file, Gradle chọn nhánh hybrid, không nén model, chạy nền bằng coroutine trên executor hoặc hàng đợi sẵn có. Nếu runtime không khả dụng sẽ quay về model nhúng cũ. Transformer chỉ là tín hiệu spam; không gỡ cảnh báo từ luật. QR đề xuất vùng khi trình đọc toàn ảnh thất bại. APK thử nhiều ABI tăng dung lượng do thư viện native. Không có runtime trả phí. Việc ghi vào assets chỉ có tác dụng trên **lần build sau**, không cập nhật ứng dụng đang cài.

## Biên bản mỗi lần chạy

`runs/<UTC>/`: `run.log`, `exit.json`, `environment.json`, `feeds.json`, `filter.json`, `split.json`, `freeze.json`, manifest train/validation, và nếu đủ dữ liệu: checkpoint, `training.json`, `evaluation.json`, `scam_nlp.onnx`, `tokenizer.json`, `qr_yolo.tflite`. Không diễn giải kết quả của self-test như độ chính xác thực tế.

| Exit | Ý nghĩa |
|---|---|
| 0 | Đã công bố pack đạt điều kiện; với --self-test chỉ là kiểm thử qua. |
| 1 | Lỗi cấu hình, nguồn, tính toàn vẹn hoặc kỹ thuật. Không tự sửa manifest. |
| 2 | BLOCKED: hết dữ liệu mới hoặc thiếu nhánh; nhánh còn lại có thể đã train và ghi điểm. Không phát hành. |
| 3 | Đã chấm, chưa đạt điều kiện thay model. Giữ nguyên bản trước. |
