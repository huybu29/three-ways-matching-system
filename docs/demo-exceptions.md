# Kịch bản demo tám loại ngoại lệ

Profile `demo` tự tạo các hóa đơn ký hiệu `1C26TNL` của nhà cung cấp `SUP-DEMO-NGOAILE` ở lần khởi động đầu tiên. Ngoại lệ do hệ thống sinh ra khi nhập chứng từ và chạy đối chiếu, không chèn sẵn, nên nhật ký kiểm toán cũng có đủ các bước.

Các bước dưới đây dùng tài khoản `matcher` nếu không ghi khác. Mở **Ngoại lệ**, bấm **Xử lý** ở dòng cần làm, chọn cách xử lý rồi bấm nút cùng tên ở cuối hộp thoại. Sau đó `approver` duyệt và `poster` ghi sổ ở **Duyệt và ghi sổ**. Hóa đơn từng có ngoại lệ có thể đòi người duyệt ghi căn cứ.

| Số hóa đơn | Tên trên giao diện | Tình huống | Cách xử lý đến khi ghi sổ được |
| --- | --- | --- | --- |
| 00000101 | Lệch đơn giá (`PRICE_VARIANCE`) | PO 10.000đ, hóa đơn 10.500đ (+5%) | **Chấp nhận mức lệch** kèm lý do |
| 00000102 | Lệch số lượng (`QTY_VARIANCE`) | Đã nhận 10, hóa đơn 12 | Nhập GRN thêm 2 cho `PO-NGOAILE-02`, rồi **Đối chiếu lại** |
| 00000103 | Chưa nhập kho (`MISSING_GRN`) | Hàng chưa nhập kho | Nhập GRN 10 cho `PO-NGOAILE-03`, rồi **Đối chiếu lại** |
| 00000104 | Hóa đơn trùng (`DUPLICATE_INVOICE`) | Cùng ký hiệu và số được nhập hai lần, lần sau bị từ chối | **Bỏ qua**, rồi bấm **Đối chiếu tự động** ở trang **Đối chiếu** |
| 00000105 | Sai thuế suất (`TAX_RATE_MISMATCH`) | PO 10%, hóa đơn 8% | **Bỏ qua** kèm lý do |
| 00000117 | Vượt hạn mức đơn hàng (`CAPACITY_EXCEEDED`) | Hóa đơn 00000107 đã giữ hết 10 của `PO-NGOAILE-07` | Hủy đối chiếu của 00000107, rồi **Đối chiếu lại** |
| 00000108 | Không có đơn đặt hàng (`MISSING_PO`) | Mã hàng `NL-BINH-CC` không có trên PO nào | Tạo PO và GRN cho mã hàng này, số lượng 2, đơn giá 600.000đ, thuế 10%, rồi **Đối chiếu lại** |
| 00000106 | Sai mã số thuế (`TAX_CODE_MISMATCH`) | Hóa đơn ghi MST `0398765430`, danh mục là `0398765432` | Danh mục sai: `admin` sửa MST nhà cung cấp, rồi `matcher` **Đối chiếu lại**. Hóa đơn sai: `approver` hoặc `admin` hủy hóa đơn để nhà cung cấp xuất lại |

Làm theo thứ tự trong bảng. `00000106` để sau cùng, vì khi mã số thuế trong danh mục đã đổi thì các hóa đơn còn lại sẽ báo sai mã số thuế.

Với sai mã số thuế, **Bỏ qua** không đủ: lần đối chiếu sau vẫn báo lại cho đến khi mã số thuế khớp.

Danh sách còn có hai ngoại lệ khác từ bộ dữ liệu demo cũ (`SEED4-…`): một lệch giá +15% và một thiếu GRN.

Dữ liệu chỉ tạo một lần. Muốn trình diễn lại nhiều lần, hãy sao lưu ngay sau lần khởi động đầu và phục hồi bản đó trước mỗi buổi, theo mục 4 và 5 của [runbook](runbook.md).
