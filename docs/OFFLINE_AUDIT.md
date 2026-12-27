# Nghiệm thu Android offline — chưa đạt điều kiện phát hành

Mốc mã 8d151ba05c299886ecee6eb65a10a16e0bbf84e2. Các đường dẫn bằng chứng
tính từ thư mục project trên máy làm việc, không công bố dữ liệu hoặc trọng số.
Sao lưu trước vòng tối ưu này (sau tích hợp Android): ../baseline-android/source.tar
SHA-256 12F32631BEB9CFAA16FAA67F9B44B934757EB32393C06635CEC5514F57856696,
APK cũ 65AEB6769C90DB9EA178C0FD17F0F5737895B6F554F6E27597C7A9C577C1AFC5.
ZIP ban đầu giữ riêng; xem [hồ sơ tích hợp](ANDROID_SMS_INTEGRATION.md).

## Kiểm tra mã và bảo mật

Đã bỏ web nhập từ gói tích hợp: index.html, server.py, requirements.txt,
sync.js, sync_state.py và hai cache Python (../verification/removed-web.json).
Không xóa bản nguồn ngoài project. Gradle không cần server; giữ công cụ train,
H0, hỗ trợ ngữ cảnh, chủ đề và model SMS. Không đổi applicationId hay khóa ký.
Không thêm API Gemini, quyền, lưu SMS hoặc đồng bộ. Phân loại không cần mạng.
INTERNET vẫn có cho Tin mới tùy chọn qua HTTPS, không phải APK chặn mạng tuyệt đối.
Manifest cấm cleartext và backup, listener yêu cầu BIND_NOTIFICATION_LISTENER_SERVICE.
Không có quyền đọc/nhận SMS trong manifest chính; không coi kiểm tra thủ công là nhận SMS nền.
Zalo phụ thuộc quyền listener và preview; không suy ra quan hệ bạn bè từ nội dung bị ẩn.
Model giữ theo vòng đời Activity, chỉ worker đọc, không cache tin; giới hạn đầu vào,
kiểm tra định dạng và trọng số, xử lý thiếu đặc trưng. Chuẩn hóa khoảng trắng không dùng
cờ regex riêng của JVM. Không thay bố cục. Đây là rà soát có giới hạn, không phải chứng nhận
không còn lỗ hổng. Chỉ nạp joblib nội bộ đáng tin cậy; không phát hành kho dữ liệu thô.

## Nguồn, giao thức và kết quả CPU

- Almeida & Hidalgo, [UCI SMS Spam Collection](https://archive.ics.uci.edu/dataset/228/sms+spam+collection),
  CC BY 4.0. ../verification/uci0.zip: 4827 ham, 747 spam theo dòng thực đọc.
  SHA-256 1587ea43e58e82b14ff1f5425c88e17f8496bfcdb67a583dbff9eefaf9963ce3.
- Prasad & Chandra, [UCI PhiUSIIL](https://archive.ics.uci.edu/dataset/967/phiusiil+phishing+url+dataset),
  CC BY 4.0. ../verification/uci1.zip: 134850 hợp lệ, 100945 phishing.
  Đảo nhãn để phishing là 1. SHA-256 0a639fd03aea6308c5b1c10c92aa23c2ce1505447a9137271865cd0badc9a59a.
- [SMS Việt](https://github.com/trannguyenthaituan251209/vietnamese_sms_dataset):
  CC BY 4.0 theo split_manifest.json hiện có; ../verification/vn-source.csv
  SHA-256 710cd7b56ef1b4aa82e72c1be0f46a5c89a5fdce8382b30874b3cea494d16e3e
  khớp manifest. Chỉ train/validation có sẵn, không lấy thêm dòng từ bản gốc.
  Nhãn gộp spam/lừa đảo, không xác thực từng vụ. Chưa có Zalo thật đủ quyền và nhãn.

UCI: tách riêng từng nguồn, NFKC, che số, thay link/email trong SMS; URL chỉ dùng
hostname, không truy cập website. Bỏ nhóm mâu thuẫn, giữ đại diện, lọc gần trùng
Jaccard trigram ≥0,8. Hai nhãn cuối domain là xấp xỉ, không phải Public Suffix List.
Không bảo đảm ẩn danh tên riêng, độc lập chiến dịch hoặc nguồn bên trong từng corpus.
Seed 20261226, thứ tự hash nhóm; 4963 SMS và giới hạn 12000 URL sau lọc.
Train 40% → validation 20%, mở rộng train 60% → validation 20% tiếp theo.
Khóa logic 993 SMS và 2400 URL cuối bằng hash trước fit, chưa chấm. Không có timestamp
từng mẫu nên KHÔNG phải cuốn chiếu thời gian hay test ngoài nguồn. Không thay test Việt.
Chọn theo FPR ≤3% ở cả hai fold rồi F1 trung bình, nếu không đạt thì chỉ tham khảo.
Kết quả **fold validation cuối**, không phải hiệu năng APK:

| Nguồn / model | TP/FP/FN/TN | Precision/Recall/F1/FPR (%) |
|---|---|---|
| SMS UCI LR |73/0/19/901|100/79.35/88.48/0|
| SMS UCI SVM |82/0/10/901|100/89.13/94.25/0|
| SMS UCI LightGBM |80/2/12/899|97.56/86.96/91.95/0.22|
| URL LR |222/43/417/1718|83.77/34.74/49.12/2.44|
| URL SVM |338/254/301/1507|57.09/52.90/54.91/14.42|
| URL LightGBM |172/31/467/1730|84.73/26.92/40.86/1.76|

SMS Việt: 2090 train, 447 validation lịch sử (328 âm, 119 dương). Không loại trừ
model ZIP từng thấy validation. Không thể suy ra mức cải thiện ngoài mẫu.

| Model | TP/FP/FN/TN | Precision/Recall/F1/FPR (%) |
|---|---|---|
| ZIP đang dùng |116/1/3/327|99.15/97.48/98.31/0.30|
| SVM masked ứng viên trước |117/8/2/320|93.60/98.32/95.90/2.44|
| LR mới |107/4/12/324|96.40/89.92/93.04/1.22|
| SVM mới |113/8/6/320|93.39/94.96/94.17/2.44|
| LightGBM mới |105/5/14/323|95.45/88.24/91.70/1.52|
| Fusion 25/25/50, ngưỡng 0.40 |116/5/3/323|95.87/97.48/96.67/1.52|

Fusion chỉ là trộn điểm ba model trên validation, chưa hiệu chuẩn xác suất hoặc
tối ưu bộ luật Android. Giữ nguyên ZIP; không đưa ứng viên vào APK. PhoBERT base
và base-v2 bị HTTP 401 khi tải, không có kết quả GPU/PhoBERT.

## Tái lập từ project (PowerShell)

Dùng Python 3.11.9 và môi trường ../bench1/requirements.txt. Dùng thư mục output mới.
Không đổi nguồn hay dùng test để chọn ngưỡng. Nhật ký ../verification/bench1.log,
bench2.log, các tệp .exit tương ứng đều ghi 0. ../bench1 và ../bench2 chứa trọng số,
grid, manifest hoặc hash trong log; seconds là thời gian fit, không tính tiền xử lý.

~~~powershell
$py = '..\.venv\Scripts\python.exe'
$data = 'E:/AntiScamUTH/model/data/processed'
& $py training/offline_benchmark.py ../verification ../repeat-uci
& $py training/vn_fusion.py $data ../repeat-vn
& $py training/validate_sms_candidate.py --train "$data/train.csv" --validation "$data/validation.csv" --out ../repeat-candidate
& $py static_test/compare_validation.py "$data/validation.csv" models/sms-original/sms_model.joblib ../repeat-candidate/candidate.joblib
javac -encoding UTF-8 -d ../verification/java static_test/SmsModelCli.java zalo-app/src/main/java/com/uth/smsguard/platform/inbox/SmsResearchModel.java
& $py static_test/check_parity.py models/sms-original/sms_model.joblib zalo-app/src/main/assets/sms_research.model "$data/validation.csv" ../verification/java
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Verify-Android.ps1 -GradleUserHome E:/AntiScamUTH/.gradle-local -Offline
& $py static_test/verify_apk_model.py zalo-app/build/outputs/apk/debug/app-debug.apk zalo-app/src/main/assets
~~~

## Build và giới hạn

../verification/offline-final.log: Gradle thành công, 87 test JVM, 0 lỗi/thất bại/bỏ qua.
Lint release 0 lỗi, 9 SetTextI18n; cảnh báo nullable Kotlin tại ba tệp test.
6 asset đúng hash. 447 SMS và 7 fixture kỹ thuật: 0 lệch quyết định Java/Python,
1 không đủ đặc trưng, sai số tối đa 6.89e-15 (làm tròn lên). p95 score JVM 0.4884 ms,
không tính nạp, UI, H0 hay giao nhận. Không phải Android runtime.

zalo-app/build/outputs/apk/debug/app-debug.apk, com.uth.smsguard.zaloprotect.field.debug
14 / 1.4.0, v2 Android Debug, SHA-256 chứng thư
3d84c86210806d2b0be53386c17c713770a237e2f1debc0c212723b18edc7b28.
SHA-256 APK EB116F8B8CB4429E9AA1DB01B75B497ACEB7A73B8688D0D6C70607BE51FE62FF.
Không phải bản ký phát hành. ADB không thấy thiết bị: chưa đối chiếu gói, phiên bản,
chữ ký đang cài, không install/uninstall/clear. BLOCKED: ảnh trước/sau, migration,
quyền, khóa màn hình, reboot, mất mạng, burst, né tránh, nhận SMS/Zalo thật,
tỷ lệ giao nhận tách biệt phân loại, RAM/pin/p95, crash và parity trên Vivo.
