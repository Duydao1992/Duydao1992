# Nhịp Ngày — cách lấy file .apk

Dự án Android đã sẵn sàng. Chọn **một** trong ba cách dưới đây.

---

## Cách 1 — Dùng GitHub, không cần cài gì (dễ nhất)

1. Tạo một repository mới trên github.com (để Public hoặc Private đều được).
2. Tải toàn bộ thư mục này lên repo đó (nút **Add file › Upload files**, kéo thả cả thư mục).
3. Vào tab **Actions** của repo, workflow **Build APK** sẽ tự chạy (khoảng 3–5 phút).
4. Chạy xong, mở dòng kết quả, kéo xuống mục **Artifacts** và tải **NhipNgay-apk**.
5. Giải nén, chép file `app-debug.apk` sang điện thoại và cài (bật *Cài ứng dụng từ nguồn không xác định*).

---

## Cách 2 — Android Studio trên máy tính

1. Cài Android Studio (miễn phí).
2. **File › Open…** rồi chọn thư mục `NhipNgay`.
3. Chờ Gradle tải thư viện lần đầu.
4. **Build › Build Bundle(s) / APK(s) › Build APK(s)**.
5. File nằm ở `app/build/outputs/apk/debug/app-debug.apk`.

---

## Cách 3 — Dùng ngay, không cần .apk

Mở đường link ứng dụng trên Chrome của điện thoại, bấm **⋮ › Thêm vào Màn hình chính**.
Biểu tượng sẽ nằm trên màn hình như một app, chạy toàn màn hình và lưu dữ liệu ngay trên máy.

---

## Ghi chú

* App chạy hoàn toàn **ngoại tuyến**, dữ liệu lưu trong máy bạn (`localStorage`), không gửi đi đâu.
* File `.apk` ở trên là bản **debug** — cài trực tiếp được, nhưng muốn đưa lên Google Play
  thì cần ký bản **release** bằng keystore riêng của bạn.
* Muốn đổi tên app: sửa `app/src/main/res/values/strings.xml`.
* Muốn sửa giao diện: sửa `app/src/main/assets/index.html` (toàn bộ app nằm trong file này).
