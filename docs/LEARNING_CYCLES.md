# Huấn luyện cuốn chiếu AntiScam UTH — kiểm toán 26/12/2026

**Quyết định: giữ nguyên APK và các model đang chạy.** Báo cáo chỉ mô tả các lượt CPU có log. Không có tập SMS/Zalo tự nhiên độc lập mới. Kết quả trên 236 SMS là đánh giá phát triển trên tập đã từng xem, không phải ước lượng chất lượng thực địa. URL dùng ngày thu thập, không phải ngày sự cố. QR chỉ dùng ảnh tổng hợp.

## 1. SMS: 1.414 train, 236 validation, không có timestamp

Bắt đầu từ chỉ mục đã khử trùng ở qa02. Loại riêng một dòng train trùng token và một dòng train cùng nhóm gần trùng với validation (mẫu chữ thường bỏ dấu, che số/URL, 4-gram Jaccard ≥ 0,80, đóng bắc cầu). Không bỏ mẫu validation. Kiểm tra lại giao nhau theo nhóm, mẫu nguồn, token và vector thưa của ứng viên. Điều này không bảo đảm các chiến dịch ngoài dữ liệu đã được tách hết. Một nguồn nên chưa thể đo độ bền khi đổi nguồn.

Vòng 1 mở rộng 470 → 706 → 942 → 1.178, mỗi lần dự báo khối 236 mẫu mới. Đây là thứ tự khối phân tầng theo nhóm, **không phải thời gian**. Vòng 2–3 dùng 5 fold nhóm trên train để hiệu chỉnh gần kích thước mô hình cuối. Fit IDF trong từng fold. Ba cách train Transformer, hồi quy logistic, SVM, kết hợp điểm cố định; chỉ chọn theo dự báo ngoài fold (OOF), khóa lựa chọn trước khi chấm validation. Không coi các điểm OOF dùng để chọn ngưỡng là test.

| Đánh giá phát triển | TN / FP / FN / TP | Precision | Recall | F1 | FPR |
|---|---|---:|---:|---:|---:|
| Transformer kiến trúc cũ fit lại, ngưỡng 0,50 | 148 / 7 / 15 / 66 | 90,41% | 81,48% | 85,71% | 4,52% |
| 1 · SVM ký tự | 153 / 2 / 17 / 64 | 96,97% | 79,01% | 87,07% | 1,29% |
| 2 · SVM ký tự, từ và bỏ dấu | 150 / 5 / 8 / 73 | 93,59% | 90,12% | 91,82% | 3,23% |
| 3 · chuẩn hóa + tiền tố trên train | 151 / 4 / 12 / 69 | 94,52% | 85,19% | 89,61% | 2,58% |

Bản Transformer đóng gói trước đây đạt F1 91,50% trên tập này, nhưng đã dùng nó để chọn epoch và có thêm một giao thoa gần trùng theo kiểm toán mới. Không dùng làm mốc độc lập. Phiên bản fit lại là đối chứng cùng dữ liệu; không so trực tiếp với tỷ lệ phát hiện lừa đảo của app. Các mô hình ở đây nhận diện **spam**, không xác minh tài khoản bị chiếm.

Vòng 2 sửa 16 nhưng sai thêm 7 so với đối chứng. Chênh lệch F1 bootstrap 3.000 lần theo nhóm, khoảng 95% từ 0 đến +12,59 điểm phần trăm: chưa có đủ bằng chứng kết luận vượt trội. Vòng 2 dùng điểm sigmoid margin 0,51 (không phải xác suất đã hiệu chuẩn); tại 0,50 trên 5 fold F1 trung bình 93,56%, độ lệch chuẩn 2,63 điểm. Vòng 3 xử lý lỗi chèn ký tự vô hình: 155 → 4 FP trong 155 mẫu lành đã biến đổi; cắt 80 ký tự 11 → 5 FP. Đổi lại FN văn bản đầy đủ tăng từ 8 lên 12. Tin gốc ngắn ≤60 ký tự còn 3/12 báo nhầm. Không loại nhóm khó.

## 2. URL: PhishVN, chỉ phân vùng train

Chỉ nhãn gold/silver không LLM. Loại 9.345 dòng thiếu ngày khỏi phép đo thời gian; không giả định ngày. Dùng danh sách hậu tố công cộng của JDK đã ghi hash, giữ lần xuất hiện đầu, loại 1.675 domain lặp, 75 mẫu số/gạch ngang và 20 gần trùng. Không dùng giao thức, www, path, query hay cột nguồn cho mô hình. 1.690 nhãn phishing từ một nguồn, 275 nhãn lành từ một nguồn khác: **nguồn dự báo được nhãn**. F1 cao vẫn có thể che lỗi lệch nguồn. Không thể xác minh bằng phép bỏ một nguồn khi chỉ còn một lớp.

Mỗi cửa sổ cách dữ liệu huấn luyện ít nhất bảy ngày. Vòng 1 chọn chỉ từ dự báo giai đoạn trước đã qua khoảng cách; vòng 2 thêm khoảng hiệu chỉnh riêng trước cửa sổ kế tiếp (LR/SVM theo host, đặc trưng hình dạng host, ExtraTrees và kết hợp). Đây là ứng viên nghiên cứu, không phải số đo bộ luật URL Android.

| Giai đoạn | Train vòng 1 | Lành / phishing | FP / FN vòng 1 | FP / FN vòng 2 |
|---|---:|---:|---:|---:|
| 09–10/2021 | 609 | 23 / 673 | 16 / 2 | 5 / 322 |
| 11/2021–08/2022 | 1.306 | 73 / 286 | 23 / 50 | 5 / 193 |
| 09–12/2022 | 1.657 | 13 / 275 | 0 / 138 | 0 / 198 |
| 2023–2025 | 1.961 | 0 / 3 | 0 / 0 | 0 / 3 |

FPR kỳ cuối không xác định. Không cộng gộp các cửa sổ để che số FN. Không thay engine hiện tại.

## 3. QR: định vị khác với giải mã

Ảnh sinh bằng OpenCV, không phải ảnh thực của người dùng. Vòng 1 mở rộng 512/1.024/1.280, refit 1.536; ứng viên giảm F1 validation 96,24% → 90,03%. Vòng 2 thêm 1.536 cảnh sinh riêng, mở rộng 1.024/1.792/2.432, refit 3.072. Chọn ngưỡng 0,40 trên dự báo ngoài fold, đóng băng trước khi chấm 960 cảnh mới đã khóa hash. Không dùng lại test QR cũ. Khối mới dùng cùng trình sinh nên chưa độc lập về nguồn.

| IoU ≥0,5 trên 960 cảnh | Cũ | Ứng viên vòng 2 |
|---|---:|---:|
| TP / vùng FP / FN | 670 / 0 / 50 | 711 / 3 / 9 |
| Precision | 100% | 99,58% |
| Recall | 93,06% | 98,75% |
| F1 | 96,40% | 99,16% |

Ba vùng FP đều trên ảnh có mã, 0/240 ảnh âm phát sinh vùng trong bộ trên. Phép kiểm riêng trên ART Vivo dùng 120 cảnh ZXing khác, không lấy dữ liệu riêng tư. Cả hai luồng giải 90/90 ảnh có mã sau khi thử cắt; giải thẳng 86/90. Khi chỉ xét crop, nhóm mã nhỏ tăng 11→22/30 nhưng nhóm sạch giảm 30→29/30. Trên 30 ảnh nhiễu không QR, số ảnh có vùng thừa tăng 22→30, không giải ra mã nào. Không coi vùng đề xuất như cảnh báo lừa đảo. Sai lệch Python/Kotlin lớn nhất 2,3842×10⁻⁶ trên 320 giá trị. Không thay file nhị phân đang chạy: ngưỡng cũ 0,60 khác ứng viên. Zalo chỉ chuyển nhãn tệp thì không có pixel để phân tích.

## Kiểm toán tái lập

Chạy lại cả bảy lượt huấn luyện trong thư mục biệt lập. So sánh 16 tệp kết quả sau khi bỏ thời gian chạy: số liệu trùng nhau. Có **143/147** tệp trọng số hay bộ biến đổi trùng từng byte. Bốn gói URL vòng 2 khác byte đệm và trường điều hướng giá trị thiếu của ExtraTrees. Kiểm tra nghiêm ngặt vẫn ghi nhận thất bại. Kiểm tra riêng trên 1.965 host có đặc trưng hữu hạn cho từng cửa sổ cho cùng điểm SVM và xác suất cây, không suy diễn sang đầu vào thiếu giá trị. Không sử dụng các gói này trong APK.

Lượt chạy lại đầu tiên gặp lỗi launcher sau khi cả sáu bước train chính và bước kiểm đã trả 0. Đã sửa cách ghép đường dẫn và chạy lại riêng kiểm tra cuối, đối chiếu hash chín đầu vào. Vòng SMS 3 chạy lại riêng. Xem qa15/reproduce.log, finalize.log, replay-sms3.log, compare.log, finite-audit.log và equivalence.json. Kết quả gốc thất bại được giữ, không đổi thành PASS. Model và dữ liệu gốc không đổi.

## Tái lập, kiểm soát và giới hạn

Chạy từ thư mục cha của project. Giữ bộ nguồn cục bộ qa02, qa12 và bằng chứng qa15. Python 3.11.9, PyTorch 2.8.0+cpu, NumPy 1.26.4, sklearn 1.5.1, OpenCV 4.11.0. Các lệnh PowerShell trong qa15 ghi cả đường dẫn môi trường. Không chạy lại tệp .ps1 cũ nếu muốn giữ log gốc.

    $env:PYTHONPATH=(Resolve-Path qa12/cpu).Path
    $env:PYTHONUTF8='1'; $env:OMP_NUM_THREADS='2'; $env:MKL_NUM_THREADS='2'; $env:OPENBLAS_NUM_THREADS='1'
    $py='E:/AntiScamUTH/.venv/Scripts/python.exe'
    $jdk=Split-Path (Split-Path (Get-Command java).Source)
    & $py -B -m unittest discover -s project/training -p 'test_*.py'
    & $py -B project/training/verify_cycles.py
    & $py -B -u project/training/replay_development.py --out qa15-fresh --psl "$jdk/lib/security/public_suffix_list.dat" --execute
    $script=(Resolve-Path project/training/sms_robust.py).Path
    Push-Location qa15-fresh
    try { & $py -B -u $script --out qa15/sms3 } finally { Pop-Location }

Đặt tên mới cho thư mục mỗi lần. Bỏ --execute để chỉ kiểm tra nguồn và tạo kế hoạch. Lượt chạy lại sử dụng liên kết cứng tới đầu vào tĩnh, không sửa hoặc mở chúng bằng trình chỉnh sửa. Không coi replay là test mới. Không nạp joblib hoặc checkpoint từ nguồn không tin cậy. Không tự học từ SMS/Zalo thật trên máy. Không tự cập nhật model. Thư mục qa15 lưu tệp protocol, freeze/selection, báo cáo, trọng số, log và exit code. Cần thêm dữ liệu đầu vào hợp pháp có ngày, nhiều nguồn cùng đủ hai nhãn, ảnh có nhiễu thực, tập mới khóa độc lập và kiểm tra hồi quy trên thiết bị trước khi xem xét triển khai.
