# Quy tắc làm việc với dự án SmartEdu

## Cơ sở dữ liệu (MySQL `smartedu_db`, cổng 3307)

- **Không được thêm, sửa, xóa dữ liệu hay đổi cấu trúc CSDL nếu chưa hỏi và được người dùng đồng ý.**
  - Áp dụng cho mọi cách: lệnh `mysql`/SQL trực tiếp, script, migration, `ALTER TABLE`, đổi `spring.jpa.hibernate.ddl-auto`,
    và cả thao tác qua giao diện ứng dụng có ghi vào DB (thêm câu hỏi vào ngân hàng, tạo/xóa bản ghi, đăng ký tài khoản...).
  - Khi cần demo hay kiểm thử mà sẽ ghi vào DB: nói rõ sẽ ghi gì, vào bảng nào, rồi chờ người dùng đồng ý.
  - Đọc dữ liệu (`SELECT`, `SHOW`) thì được phép.
