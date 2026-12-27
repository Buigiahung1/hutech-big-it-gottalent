# AntiScam UTH | Cẩm nang thuyết trình và phản biện

[Trang chủ](../README.md) · [Số liệu kiểm chứng](BENCHMARKS.md) · [Nhật ký](PROJECT_HANDOFF.md) · [Cẩm nang](PITCH_AND_QA_HANDBOOK.md)

> **Lưu ý:** Các mốc cũ mô tả đúng thời điểm thử nghiệm, không phải trạng thái hiện tại. Bằng chứng QA chi tiết và APK được lưu riêng; bản công khai chỉ dẫn tên hồ sơ nội bộ, không phát hành nhật ký thiết bị.


## V19 · Bản dùng trên Vivo V2116 | 27/12/2026

**Cách chứng minh cập nhật thật.** Mở [Actions](https://github.com/Buigiahung1/hutech-big-it-gottalent/actions/workflows/daily_threat_sync.yml) và [manifest](https://raw.githubusercontent.com/Buigiahung1/hutech-big-it-gottalent/threat-feed-v19/threat_manifest.json). Đối chiếu phiên bản, SHA-256 và trạng thái trên máy với [bảng nghiệm thu QA33](BENCHMARKS.md#nghiệm-thu-qa33). Nếu đã mới nhất, không xóa dữ liệu để ép tải. Có thể có độ trễ bộ nhớ đệm. Cập nhật chỉ báo không có nghĩa là train lại AI.

**QA33 · 1.9.0 (19).** [Nhánh OTA](https://github.com/Buigiahung1/hutech-big-it-gottalent/tree/threat-feed-v19) · [Kết quả QA31 và giới hạn](BENCHMARKS.md) · [Hồ sơ cài đặt](PROJECT_HANDOFF.md). Không nhập dữ liệu cá nhân khi trình diễn.

**Thông điệp 20 giây.** “AntiScam UTH giúp người dùng dừng lại trước khi chuyển tiền, gửi OTP hay mở tệp đáng ngờ. Máy tự phân tích nội dung được Android cho phép, kể cả khi mất mạng. Khi cảnh báo, người dùng có thể xem lý do và xuất báo cáo. Không có cảnh báo không đồng nghĩa với an toàn.”

Bản trước QA32 · Be Vietnam Pro (nội bộ: `qa32/app-debug.apk`) · Xác minh trên Vivo (nội bộ: `qa32/vivo-verify.log`) · [Nhật ký V19](./PROJECT_HANDOFF.md) · Tổng hợp kiểm thử (nội bộ: `qa32/test-final.log`)

**Bản đối chứng font (QA32):** SHA‑256 `B9968CB31F8368665F7538B4B19AD0D5917AEBA6285A52920B1B85B4CC03B9F0`. Chỉ thay kiểu chữ và xử lý mép dưới thẻ “Lượt gần nhất”. 15/15 tài nguyên và model (nội bộ: `qa32/compare.log`) khớp QA31; 183 Debug, 180 Release và Lint (nội bộ: `qa32/verify.log`) đạt. Kiểm tra cỡ chữ (nội bộ: `qa32/reveal/after-1.3.log`) trên máy ảo, không phải ảnh Vivo. Các số đo tốc độ và thử nghiệm Zalo thật dưới đây thuộc các lần đo trước, không đo lại cho thay đổi font.

### Kịch bản 90 giây

1. **0–15 giây · Chỉ vào trạng thái offline.** Vào Bảo vệ Zalo, kéo xuống dòng cơ sở dữ liệu. Đây là thời điểm tạo danh sách, không phải thời điểm AI tự học. Máy vẫn tra cứu khi mất mạng. Nhấn **Kiểm tra cập nhật ngay**. “Đã có bản mới nhất” là kiểm tra thành công nhưng không tải lại; “Cập nhật thành công” chỉ xuất hiện sau khi ghi bản mới.
2. **15–35 giây · Một đối chứng và một cảnh báo.** Trong SMS, thử “Chiều nay nhóm mình học ở thư viện nhé”, rồi “Gửi mã OTP cho mình 123456”. Đây là ví dụ giả lập, không phải OTP thật hay tin nhắn từ nhà mạng. Không tự gửi đến bất kỳ ai. Nếu diễn Zalo thật, nhờ người thứ hai gửi mẫu trên Wi‑Fi; phải phân biệt “chưa nhận thông báo” và “đã nhận nhưng không cảnh báo”.
3. **35–65 giây · Quét tệp, không cài tệp.** Zalo → Quản lý kết nối → Kiểm tra ảnh, QR hoặc tệp → Download → demo_trojan_sample.apk (nội bộ: `qa31/apk/demo_trojan_sample.apk`). Chỉ chọn từ trong AntiScam. Dự kiến đỏ, 3/3 dấu hiệu quyền và 4/4 chuỗi API. Tệp không ký, không lớp/method thực thi; dấu hiệu tĩnh không phải mã độc thật. Đã xác minh vị trí và hash trên Vivo (nội bộ: `qa31/demo-vivo.log`); quét và xuất đã kiểm trên máy ảo (nội bộ: `qa31/probe/green.log`).
4. **65–90 giây · Giải thích cảnh báo.** Bấm **Báo cáo pháp y → Xuất báo cáo JSON**, chọn nơi lưu trên máy. Chỉ ra nguồn, UTC, nhóm kỹ thuật và SHA‑256. Trong JSON, băm UTF‑8 của giá trị chuỗi `evidence` sau khi giải mã JSON, không băm cả tệp. Hash APK mẫu là `28e1c1fcb0823cd7883e7705ad7ddd32ffde3c349e97d699b6767bac2f6e0332`. Hash phát hiện thay đổi khi so với mốc tin cậy, không phải chữ ký số.

### Ba lớp bảo vệ: nói đúng phần đã làm

- **V17 – URL và tính liên tục:** Tra host rồi đường dẫn + query trong [Bloom](../zalo-app/src/main/java/com/uth/smsguard/ThreatBloom.kt). Khớp cho tín hiệu Intel 1,0, không cần chạy Transformer cho đích đó. Không khớp vẫn còn quy tắc cấu trúc và ONNX ngưỡng 0,5986. Một trang trên dịch vụ chia sẻ không tự động khiến cả nền tảng bị chặn. Bloom có thể báo nhầm. [Watchdog](../zalo-app/src/main/java/com/uth/smsguard/AntiTamperingWatchdog.kt) theo dõi quyền và kết nối khi bật bảo vệ; tách trường hợp mất quyền với mất kết nối tạm thời (chờ 10 giây), có kiểm tra dự phòng 60 giây khi tiến trình sống. Không tự cấp lại quyền; không khẳng định thay đổi là do mã độc. AntiScam không xin quyền vẽ đè chỉ để giám sát nó.
- **V18 – cửa sổ, APK và giải thích:** Bảo vệ chạm trong AntiScam và ẩn lớp phủ trên Android hỗ trợ. Cài đặt → Bảo vệ thiết bị → Cảnh báo cửa sổ phủ là tùy chọn riêng, cần người dùng đồng ý và chủ động bật Trợ năng. Dùng loại cửa sổ Android cho phép thấy, lớp, vùng giao nhau và ứng dụng sở hữu; không duyệt chữ, OTP, bàn phím, không chụp màn hình. Không thấy mọi lớp phủ, không khẳng định luôn phân biệt được loại window gốc. Xem [giới hạn API](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#getWindows()) và [tapjacking](https://developer.android.com/privacy-and-security/risks/tapjacking). [Phân tích APK](../zalo-app/src/main/java/com/uth/smsguard/ApkForensicsAnalyzer.kt) đọc manifest và bảng chuỗi DEX, có giới hạn kích thước, không chạy tệp. Một chuỗi tên hàm không chứng minh lệnh đó thực sự chạy. Thiếu nội dung hoặc quét dở không có nghĩa an toàn.
- **V19 – làm mới chỉ báo, không đổi trọng số:** [Workflow](../.github/workflows/daily_threat_sync.yml) mỗi 6 giờ và chạy tay trên nhánh mặc định. [Worker](../zalo-app/src/main/java/com/uth/smsguard/ThreatSyncWorker.kt) mặc định tắt; Cài đặt → Bảo vệ thiết bị → Cập nhật nguy cơ mỗi 12 giờ, cần mạng và pin không yếu. Không bảo đảm chạy đúng từng phút. Thủ công: **Kiểm tra cập nhật ngay**. Tải HTTPS cố định, giới hạn dung lượng, kiểm phiên bản/SHA‑256/mật độ bit, ghi nguyên tử, dùng tệp hợp lệ trong bộ nhớ riêng trước, lỗi thì đọc asset. Không gửi URL người dùng quét. SHA‑256 không chống được tình huống cả manifest và dữ liệu ở nguồn bị thay thế. Phát hành thử đến kho cục bộ (nội bộ: `qa31/intel/local.log`) thành công; địa chỉ thật (nội bộ: `qa31/intel/remote.log`) trả 404 tại lúc kiểm tra. Đây là trạng thái của địa chỉ cũ. Xem mục QA33 trong nhật ký để đối chiếu địa chỉ mới.

**Mã ATT&CK là hướng điều tra, không phải kết tội.** [Ánh xạ và điểm số](../zalo-app/src/main/java/com/uth/smsguard/Evidence.kt): SMS, Zalo, URL và QR dẫn tới [T1660](https://attack.mitre.org/techniques/T1660/); dấu hiệu lớp phủ [T1417.002](https://attack.mitre.org/techniques/T1417/002/); mất bảo vệ [T1629.003](https://attack.mitre.org/techniques/T1629/003/). APK có thể gợi ý [T1476](https://attack.mitre.org/techniques/T1476/), [T1453](https://attack.mitre.org/techniques/T1453/), [T1636.004](https://attack.mitre.org/techniques/T1636/004/), [T1513](https://attack.mitre.org/techniques/T1513/), [T1407](https://attack.mitre.org/techniques/T1407/) hoặc [T1628.001](https://attack.mitre.org/techniques/T1628/001/) theo chỉ báo. XAI ở đây là các tín hiệu và ngưỡng thực dùng, không phải xác suất lừa đảo hoặc SHAP. Không gán kỹ thuật nếu chưa đủ dữ kiện.

### Phản biện về độ chính xác

| 216 URL validation đã dùng | TP / FP / FN / TN | Precision | Recall | F1 | FPR |
|---|---|---:|---:|---:|---:|
| V16 và V19 khi tắt Bloom | 30 / 4 / 51 / 131 | 88,24% | 37,04% | 52,17% | 2,96% |
| V19 bật Bloom | 68 / 6 / 13 / 129 | 91,89% | 83,95% | 87,74% | 4,44% |

**Đã vượt 90% Recall và dưới 3% FPR chưa? Chưa.** Trong đối chiếu từng nguồn (nội bộ: `qa31/metrics/metrics.json`), 65/65 mẫu Phishing.Database trùng chỉ báo; bắt thêm 38 ca đã biết, không chứng minh tổng quát hóa. Nhóm OpenPhish ngoài danh sách bắt 3/16. Tranco là mẫu đối chứng theo độ phổ biến, không được bảo chứng sạch; 2 va chạm Bloom làm báo nhầm tăng từ 4 lên 6/135. Không dùng nhóm đã thấy để tinh chỉnh, không mở Golden. Không gộp con số này với SMS, QR hay Zalo.

**Nguồn và quyền sử dụng?** [Phishing.Database](https://github.com/mitchellkrogza/Phishing.Database), [MIT](../zalo-app/src/main/assets/threat_license.txt), SHA từng nguồn trong [manifest](../zalo-app/src/main/assets/threat_manifest.json). 407.942 khóa trong 499.200 byte. Đối chiếu Kotlin (nội bộ: `qa31/intel/parity.log`) nhận đủ khóa đã mã hóa, không phải Recall tự nhiên. [Điều khoản OpenPhish](https://openphish.com/terms.html) hạn chế tạo bản phái sinh và phân phối, nên không đóng gói khi chưa có phép bằng văn bản.

### Tốc độ và bằng chứng trên Vivo thật

| Tác vụ | Lần đầu đợt 1 (ms) | Trung bình sau làm nóng (ms) | p95 cao nhất trong 3 đợt (ms) |
|---|---:|---:|---:|
| URL ONNX | 120,228 | 0,552 | 0,818 |
| Đề xuất vùng QR | 32,167 | 3,003 | 3,813 |
| Bloom, host và đường dẫn không khớp | 0,607 | 0,045 | 0,136 |
| Quyết định văn bản thử nghiệm | 26,358 | 4,497 | 6,955 |

Ba đợt đo (nội bộ: `qa31/bench.csv`), mỗi đợt 5 lần làm nóng và 50 lượt/tác vụ. Không tính thời gian chờ thông báo, giải mã toàn ảnh hay vẽ UI. PSS tiến trình cao nhất trong các mốc sau benchmark là 87.407 KiB, không phải riêng model. Bloom trung bình dưới 0,1 ms nhưng không phải mọi lượt. Cảnh báo giả lập (nội bộ: `qa31/alert.log`) xác minh từ hàng nhận trong ứng dụng tới thông báo Android đang hoạt động, không chứng minh tin Zalo thật đến máy hay người dùng đã thấy.

**Bản đối chứng trước đổi font (QA31):** Field debug (nội bộ: `qa31/app-debug.apk`) SHA‑256 `DC00156B7DCE9BD6066262695D5294CC93BF2BBD271A82FCD1FFAF4B52049F82`. Đối chiếu 12 tệp (nội bộ: `qa31/assets.log`) nguyên trạng với V16 thực cài: QR là qr_yolo.tflite, URL là url_host.onnx, SMS có sms_transformer.bin. Không có scam_nlp.onnx trong bản V16 này. Unit và Lint (nội bộ: `qa31/verify.log`) 183 Debug, 180 Release, không lỗi/bỏ qua; không cộng thành 363 ca độc lập. Tọa độ (nội bộ: `qa31/geometry.log`) 90/90 quan sát giữ nguyên trên máy ảo, không phải so sánh pixel Vivo. Không cấp quyền nhạy cảm, không ép thử với tài khoản ngân hàng, không suy diễn ổn định dài hạn.

---

## Tư liệu lịch sử V15–V16 · Không dùng các số liệu bên dưới thay cho V19


**Bản demo Android 1.4.0 · versionCode 16 · Vivo V2116** · [Nhật ký 01–143](./PROJECT_HANDOFF.md) · APK v16 (nội bộ: `qa26/app-debug.apk`)

## Bản 16 — số liệu dùng khi thi

**Câu chốt:** “Chúng em giữ nguyên model, bổ sung quy tắc theo cấu trúc từng URL và phát hiện thêm 11 trong 81 ca dương trên validation, không tăng số báo nhầm trong 135 mẫu đối chứng. Khả năng phát hiện vẫn dưới một nửa, nên ứng dụng hỗ trợ xác minh chứ không chứng nhận đường dẫn an toàn.”

| Cùng 216 mẫu phát triển | TP / FP / FN / TN | Recall | FPR | Precision | F1 |
|---|---|---:|---:|---:|---:|
| v15 | 19 / 4 / 62 / 131 | 23,46% | 2,96% | 82,61% | 36,54% |
| v16 | 30 / 4 / 51 / 131 | 37,04% | 2,96% | 88,24% | 52,17% |

**Vì sao không chặn mọi .xyz?** Tên miền rẻ, rút gọn hay nhiều gạch ngang chỉ là dấu hiệu. Chấm trên từng đích, không cộng hai liên kết khác nhau. Tín hiệu yếu cần phối hợp; IP trực tiếp hoặc HTTP đi kèm từ nhạy cảm đủ ba điểm. Không truy vấn chứng chỉ, không mở đích. Cổng còn giữ ngưỡng ONNX 0,5986 và quy tắc cũ. Tranco là đối chứng phổ biến, không đảm bảo sạch; khác biệt định dạng và nguồn có thể làm kết quả lạc quan. OpenPhish 3/16, Phishing.Database 27/65. Đây là JVM + ONNX trên máy tính, không phải test độc lập. Ma trận (nội bộ: `qa26/hybrid.log`).

**Đợt đo cũ QA26 trên Vivo V2116:** ba đợt, mỗi đợt 50 lần sau làm nóng, cùng đầu vào thử. Trung bình URL 0,539 ms, QR 3,130 ms. P95 cao nhất trong ba đợt lần lượt 0,865 và 4,651 ms. Đây là thời gian gọi runtime, không phải nhận tin đến hiện cảnh báo. PSS toàn tiến trình lấy mẫu 89,85–107,11 MiB, không phải RAM riêng từng model. Số đo (nội bộ: `qa26/performance.json`) · PSS (nội bộ: `qa26/pss.log`).

**Cảnh báo đã được xác minh tới đâu?** Mẫu giả lập nội bộ đi qua bộ tiếp nhận Zalo, khớp ca thử, được xếp khẩn và Android ghi nhận thông báo ID 21. Log xác nhận (nội bộ: `qa26/alert2.log`). Không khẳng định Zalo đã truyền tin, người dùng đã nhìn thấy hoặc mọi chế độ nền đều hoạt động. Dùng hai máy gửi thật để kiểm tra phần đó. Không dùng mẫu mô phỏng để tính độ chính xác.

**Hồ sơ 141–143:** 160/160 JVM và hash model (nội bộ: `qa26/verify.log`) · Lint (nội bộ: `qa26/lint.txt`) · Cài và đối chiếu (nội bộ: `qa26/install.log`) · Chạy probe (nội bộ: `qa26/probe.ps1`). SHA-256 v16: DAF25963B8831260A5EDEF91F290C0155818873ECA1A56809003CA2DE14DCFAE. Không trình chiếu log có định danh. Các số v15 bên dưới là lịch sử.

## Mở đầu trong 45 giây

“Điều chúng em muốn ngăn là khoảnh khắc một người sắp gửi mã xác thực hoặc cài ứng dụng từ một tin nhắn đáng ngờ. AntiScam UTH phân tích trên điện thoại, đưa ra dấu hiệu và gợi ý hành động trước khi người dùng quyết định. Ứng dụng dùng quy tắc cho các yêu cầu nguy hiểm và mô hình học máy cho một số tín hiệu khó mô tả. Nếu hệ điều hành không cung cấp nội dung, ứng dụng không thể coi đó là tin an toàn. Hôm nay chúng em sẽ trình diễn một ca cảnh báo, một ca đối chứng và cho thấy vì sao giảm báo nhầm chưa đủ để tuyên bố thành công.”

## Demo 3 phút

| Thời gian | Thao tác | Điều cần nói |
|---|---|---|
| 0:00–0:30 | Mở bản debug, kiểm tra trạng thái bảo vệ, quyền thông báo, chế độ không làm phiền. | Chỉ người dùng cấp quyền. Không mở hộp thư riêng trước hội đồng. |
| 0:30–1:10 | Dùng cuộc trò chuyện thử. Người trình bày tự gửi “Chiều nay mình gặp ở thư viện nhé”, rồi “Gửi cho mình mã OTP để xác nhận ngay”. | Hai câu minh họa, không phải dữ liệu tự nhiên. Không dùng OTP thật. Quan sát riêng thông báo Zalo, lịch sử, cảnh báo. Nếu thiếu thông báo, chưa thể quy lỗi cho AI. |
| 1:10–1:50 | Dùng chức năng kiểm tra ảnh với QR được phép. So sánh ảnh không QR. Không mở đích, không cài tệp. | Giải mã toàn ảnh trước. Nếu thất bại, YOLO đề xuất vùng, ZXing thử đọc lại. Hộp dự đoán không phải bằng chứng lừa đảo. |
| 1:50–2:25 | Không cần mạng cho phân tích mẫu cục bộ. So sánh đường dẫn thông thường và đường dẫn tệp cài đặt trong môi trường thử. | Zalo vẫn cần mạng để nhận tin; kiểm tra cục bộ khác tiếp nhận qua mạng. Không khẳng định đã quét nội dung máy chủ. |
| 2:25–3:00 | Trình bày bảng dưới và giới hạn. | Không gọi số validation là kết quả người dùng thực. |

Nếu Zalo không chuyển nội dung: kiểm tra quyền, chế độ ẩn nội dung, trạng thái nền và DND. Chuyển sang kiểm tra mẫu cục bộ và nói rõ đây là đường kiểm tra khác. Không cấp quyền hộ người dùng, tắt FLAG_SECURE hoặc xóa dữ liệu để cứu demo.

## So sánh lịch sử đến v15

Chỉ validation phát triển QA22, không train lại, không mở Golden để chọn ngưỡng. Thứ tự ma trận: **TP / FP / FN / TN**.

| Phép đo | Ma trận | Recall | FPR | F1 |
|---|---:|---:|---:|---:|
| URL ONNX 0,35 | 77 / 119 / 4 / 16 | 95,06% | 88,15% | 55,60% |
| URL ONNX 0,5986 | 19 / 4 / 62 / 131 | 23,46% | 2,96% | 36,54% |
| URL 0,80 hoặc 0,90 | 0 / 0 / 81 / 135 | 0% | 0% | 0% |
| QR cấp ảnh FP16 0,55 | 19 / 17 / 2 / 12 | 90,48% | 58,62% | 66,67% |
| QR cấp ảnh INT8 0,65 + khung gần vuông | 14 / 4 / 7 / 25 | 66,67% | 13,79% | 71,79% |

- **URL:** 81 dương từ hai feed, 135 tên miền Tranco làm đại diện âm, không bảo chứng sạch. Chọn F1 lớn nhất với FPR <3%, lưới 0,0001. Precision 82,61%. Giảm 115 báo nhầm nhưng mất 58 ca phát hiện. Chỉ thêm một FP là vượt 3%. Không phải bảo đảm ngoài thực tế.
- **Kiểm tra chéo:** phát lại 216 đầu vào bằng Decision trên JVM, không H0, điểm ONNX tính trên máy tính; 211 host khớp callback, cùng ma trận. Không phải đo toàn bộ app trên Vivo.
- **QR:** 21 ảnh dương và 29 âm, chủ yếu đối chứng mã vạch, không đại diện hóa đơn. F1 định vị IoU ≥0,5 tăng 57,63% → 66,67% (13 đúng, 5 dư, 8 thiếu). FP16 và FP32 cùng kết quả, sai khác tensor tối đa 0,00955; chưa thấy bằng chứng lỗi giải mã trên máy tính. INT8 ở 0,55 vẫn nhầm 16/29. Tăng ngưỡng có tác dụng chính; lọc 0,75–1,35 không giảm thêm trên ảnh 128². Android tính tỷ lệ trên ảnh gốc, cần đo riêng.
- **Không trộn tập:** 74,58% F1 định vị và 13,16% FPR là Golden lịch sử INT8 ở cấu hình trước. Không gán cho bản 15. FPR = FP/(FP+TN); Recall = TP/(TP+FN). Không lấy FPR vùng QR làm tỷ lệ cảnh báo lừa đảo.

## Hỏi đáp nhanh

**Cổng kép quyết định thế nào?** Khi có host, bản debug nhận diện một số tên gần giống ngân hàng/cơ quan và đuôi cài đặt, hoặc điểm host ≥0,5986. Bốn miền google.com, vnexpress.net, vietcombank.com.vn, uth.edu.vn và dạng www được miễn nhánh bổ sung, không miễn mọi tên miền con. Không cho một link tin cậy xóa rủi ro của link khác, cảnh báo OTP hoặc quy tắc độc lập. Ngữ cảnh khuyến cáo vẫn được xét. Tối đa bốn suy luận mới mỗi quyết định. Trường đã che URL không được dựng lại để chấm.

**Có biết tuổi tên miền không?** Không. Lịch sử trong phiên không phải ngày đăng ký. Transformer dùng tối đa 47 ký tự host, không đọc trang web, không biết tài khoản hợp pháp bị chiếm quyền. Quy tắc xét thêm đường dẫn. Không tuyên bố chặn mọi link.

**Có đọc hết Zalo, tệp và ảnh không?** Không. Phụ thuộc nội dung Android chuyển cho ứng dụng, quyền và tệp có thể truy cập. Nhắc người lạ không chứng minh đã đọc được tin. Không tự tải tệp từ liên kết. Không coi kiểm tra trích đoạn là quét mã độc đầy đủ.

**Vì sao không báo 95%?** Recall URL 95,06% ở ngưỡng cũ đi kèm 119 báo nhầm. Bản mới bỏ sót 62/81. Chưa đạt đồng thời hai mục tiêu. Spam SMS, gian lận, phát hiện QR và nhận thông báo là bốn nhiệm vụ khác nhau.

**Dữ liệu có rò rỉ không?** Đã kiểm hash, nhóm, gần trùng và cách ly lịch sử trong các vòng trước. 2.991 SMS trùng không dùng như dữ liệu mới. Validation đã xem nhiều lần; cần test mới theo nguồn, thời gian, domain và hội thoại. Không khẳng định tuyệt đối không rò rỉ.

**Có cần cloud?** Không cần Gemini hay backend để suy luận. Cập nhật tin tức và nhận Zalo cần mạng. Không đưa tin nhắn riêng hoặc địa chỉ độc hại lên màn hình demo.

## Bản đồ nhật ký 01–143

| Mục | Điều cần nhớ |
|---|---|
| 01–18 | Truy nguyên hash, tái lập 447 validation; UCI URL LR bỏ sót 422/625, không phải model APK. SMS spam tiếng Anh không đại diện gian lận Việt. Điểm 5,3 rồi 6,6. |
| 19–32 | Xác minh chuỗi SMS/ART, thử độ bền URL, tách dấu vết nhận tin; ZL-009 ban đầu không đủ căn cứ. |
| 33–54 | Lệch thời gian làm tin mới bị loại trước worker. Bản sửa lịch sử đạt ZL-009 3/3, biến thể và đối chứng; không phải kết quả v15. |
| 55–85 | Nhóm, tải dồn, màn hình khóa, khung hình và nhắc người lạ. Một số phép thử chỉ đo khoảng cách sự kiện, không xác nhận đầy đủ nội dung. |
| 86–96 | OCR, tệp, QR, Transformer và tự động xử lý media. Phép thử nhân trên ART không thay thế luồng Zalo thật. |
| 97–111 | Các vòng train, kiểm tra tái lập và loại ứng viên không đạt. Mốc 7,50/10 trước V3, không phải điểm bản này. |
| 112–124 | V3/V4, giao diện, hướng dẫn, quyền riêng tư, xử lý không đủ dữ liệu và kiểm tra Vivo v14. |
| 125–134 | Tự động hóa, khóa lịch sử, chuyển sang dữ liệu thật, QR Golden 67 ảnh. Không lấy tập đã mở làm test mới. |
| 135–139 | 900 URL ban đầu không phải 900 mẫu độc lập. Tranco đại diện âm, 180 trang một cuốn sách; lặp nền khó gây giảm F1. QA24 thử FP16 và URL riêng. |
| 140 | Chỉ thay ngưỡng, logic và phục hồi INT8. 158/158 JVM, Lint sạch, cập nhật trực tiếp v14→15 và xác nhận APK đang cài. |

## Hồ sơ nghiệm thu lịch sử v15

- Debug com.uth.smsguard.zaloprotect.field.debug, 1.4.0 (15). SHA-256 APK: 86466df4436079bd7b3194d44cf3e44b8bb7c59b141f547a52d90edb10237404.
- URL (nội bộ: `qa25/url.json`) · QR (nội bộ: `qa25/qr.json`) · JVM (nội bộ: `qa25/hybrid.log`) · Kiểm tra APK (nội bộ: `qa25/verify.log`) · Build (nội bộ: `qa25/final.log`) · Lint (nội bộ: `qa25/lint.txt`) · Cài và mở Vivo (nội bộ: `qa25/install.log`). Không trình chiếu log thô có định danh thiết bị.
- Tái lập từ thư mục cha dự án với môi trường QA24: chạy [đánh giá](../ai_pipeline/gate15.py), build (nội bộ: `qa25/build.ps1`), kiểm tra (nội bộ: `qa25/verify.py`). Không chạy lại cài đặt khi máy đã ở v15.
- **VERIFIED:** signer khớp, APK kéo lại trùng SHA, mở MainActivity. **FAILED:** Recall URL và FPR QR chưa đạt. **UNVERIFIED:** inference thật v15, cảnh báo Zalo đầu cuối, dữ liệu sau cập nhật, pin, p95 và độ ổn định dài hạn. **BLOCKED:** SMS qua mạng di động khi không có SIM.
- Bước tiếp: đo ba lượt độc lập và đối chứng tại Vivo, tách nhận sự kiện → phân tích → hiển thị. Ghi mã ca, thời gian và kết quả, không lưu nội dung riêng. Chưa nâng điểm hoặc công bố production.

## Bổ sung v16 — Zalo thật, mục 145

Ngày 27/12, một tin thử ZL-004 được gửi qua Zalo thật đến Vivo. Ứng dụng nhận diện yêu cầu mã bí mật, gửi cảnh báo ID 21 sau 23 ms tính từ callback; người dùng xác nhận thấy cảnh báo đỏ. Đây là một lần thử có kiểm soát, không phải p95 hay độ chính xác trên tin tự nhiên. Dấu vết (nội bộ: `qa26/live/event16.log`).
