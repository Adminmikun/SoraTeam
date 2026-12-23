# SoraTeam v1.0.0 — Đặc Tả Kiến Trúc Kỹ Thuật

- **Nền tảng**: Leaf / Paper `26.2` (`io.papermc.paper:paper-api:26.2.build.135-stable`, `api-version: '26.2'`)
- **JDK**: Java 25 (`<maven.compiler.release>25</maven.compiler.release>`)
- **Lưu trữ**: SQLite chế độ `WAL` (`sorateam.db`) với luồng ghi bất đồng bộ đơn luồng (`SingleThreadExecutor`) chống khóa bảng, đồng bộ toàn bộ khi `onDisable()`.
- **Múi giờ chuẩn**: `Asia/Ho_Chi_Minh` (`UTC+7`) cho toàn bộ chu kỳ reset nhiệm vụ ngày/tuần và giới hạn điểm.
- **Định danh người chơi**: 100% lưu theo `UUID` (tương thích hoàn toàn với Geyser/Floodgate không prefix).
- **Bảo vệ tương thích**:
  - Không dùng Tag/Prefix Bang (nhường hoàn toàn cho `DeluxeTags` & `LPC-Pro`).
  - Đất Bang kiểm tra chồng lấn với `GriefPrevention` trước khi cho phép claim.
  - Đồng phục Giáp Trim (Lv.5+) gắn PDC riêng và tự bỏ qua giáp đang gắn hiệu ứng của `SoraPass`.
  - Góp vật phẩm Lv.6–10 kiểm tra chặt: độ bền 100%, không enchant, không PDC/đồ custom VIP.
