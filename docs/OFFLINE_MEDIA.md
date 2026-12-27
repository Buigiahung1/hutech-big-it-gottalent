# Kiểm tra tệp, QR, ảnh và văn bản trên Android

* Từ trang Zalo của AntiScam, chọn **Kiểm tra ảnh, QR hoặc tệp** hoặc dùng mục
  chia sẻ của Android để gửi một ảnh hoặc tài liệu cho AntiScam. Không cần quyền đọc cả thư viện.
  Không nhập OTP thật. Ứng dụng không bấm liên kết, mở trình cài đặt hay chuyển tiền.
* Mặc định chỉ xử lý văn bản xem trước Zalo khi đã bật bảo vệ. Trong Cài đặt có lựa chọn
  **Tự quét ảnh, QR và tệp Zalo**. Sau khi đồng ý một lần, xử lý khi nhận được
  ảnh lớn hoặc tệp do nhà cung cấp Zalo cấp quyền đọc tạm trong thông báo.
  Không yêu cầu chọn từng tệp. Khi Android chỉ cung cấp nhãn ảnh hoặc tệp,
  lời nhắc chưa thể quét được giới hạn một lần mỗi hai phút, không phải kết luận lừa đảo.
  Không có thông báo thì không thể quét. Trợ năng nhắc người lạ không lấy ảnh hay chữ.
* Máy giới hạn một tệp tối đa 8 MiB, ảnh nén đến 64 triệu pixel trước khi hạ mẫu,
  cạnh sau hạ mẫu tối đa 1600 px, OCR tiếng Việt. Ảnh nghiêng, nhòe, cắt, mã quá nhỏ
  hoặc bị che có thể không giải được. Chỉ kết quả giải mã thành công mới được đọc như QR.
* Tên tệp, MIME, phần đầu tệp, thư mục ZIP và một số dấu hiệu PDF/Office là chỉ báo;
  không phải phần mềm diệt virus, không xác thực chủ tài khoản QR hay website. Ảnh động
  chỉ xét khung đầu. Không xem kết quả âm tính là bảo đảm an toàn.
  Văn bản UTF-8 giới hạn 4096 ký tự. PDF chỉ xét chuỗi Tj/URI đơn giản, không render
  hay giải mã stream. Office chỉ xét một số nút chữ thuộc tối đa 32 mục ZIP đầu,
  giới hạn tổng 512 KiB sau giải nén trong RAM, không ghi tệp con.
* Hành vi chuyển tiền gấp, đổi thiết bị/tài khoản và từ chối xác minh chỉ là dấu hiệu,
  không chứng minh tài khoản đã bị chiếm. Không tạo hồ sơ cá nhân theo tên hiển thị.

## Hai mô hình thử nghiệm

1. **SMS Transformer**: 1 đầu attention, embedding 16, 48 token băm, FFN 32.
   Nhãn nguồn là tin rác, không phải nhãn lừa đảo. 1.415 train, 236 validation từ
   tập phát triển đã loại trùng; cách ly 1 mẫu train trùng sau token hóa. Chọn epoch 17/20
   theo validation trên CPU, seed 42017. TN/FP/FN/TP = 153/2/11/70; recall 86,42%,
   F1 91,50%. Không có test độc lập mới. Chỉ chạy đối chiếu; không thay thế H0, SVM hay
   quyết định cảnh báo. Không dùng điểm spam làm bằng chứng người gửi lừa đảo.
2. **Định vị QR kiểu YOLO**, không phải trọng số Ultralytics: một lượt CNN, lưới 8×8,
   objectness và bốn tọa độ, NMS. Train/validation/test là **ảnh tổng hợp** khác seed
   (1536/256/320), chọn epoch 11/14. Tại IoU ≥ 0,5 có TP/FP/FN = 218/0/22
   trên test tổng hợp. Không suy ra tỷ lệ giải đúng QR, phát hiện phishing hay hiệu quả
   trên ảnh Zalo thật. Chỉ đề xuất vùng cắt cho ZXing khi giải cả ảnh thất bại.

## Tái lập trong bản sao

Chạy từ thư mục cha của project, với Python 3.11, torch 2.8.0, numpy 1.26.4,
OpenCV 4.11.0. Dùng thư mục đầu ra mới. Không chép đè trọng số cũ.

    python -B -u project/training/sms_transformer.py --dev qa02 --out reproduction/sms
    python -B -u project/training/qr_yolo.py --out reproduction/qr
    cd project
    gradlew.bat --offline :app:test :app:lintRelease :app:assembleDebug

Nguồn SMS cần bộ chỉ mục qa02/sms-clean/indices.csv và hai tệp train/validation
từ qa02/rebuilt, không lấy test. Đối chiếu SHA trước khi so sánh. Script QR từ chối
ghi đè model khác byte; nếu kiểm tra lại dùng bản sao riêng. Đối chiếu số thực chuẩn
trong src/test/resources và SHA model đóng gói trước khi nghiệm thu.
Xem [thư viện và giấy phép](../zalo-app/licenses/OFFLINE_SCAN.md).
