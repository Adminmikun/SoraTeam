# SoraTeam v1.0.0

Plugin Bang Hội / Team thiết kế riêng cho máy chủ **SoraMC** (nền tảng **Leaf / Paper 26.2**, **Java 25**, hỗ trợ cross-play **Java + Bedrock Geyser/Floodgate**).

## Tính năng cốt lõi

- **Lệnh song song thân thiện**: `/team` và `/banghoi` (alias `/bh`, `/sorateam`) cho người chơi; `/teamchien` (`/bhchien`) cho ghép trận PvP; `/teamadmin` (`/bhadmin`, `/sorateamadmin`) tách biệt hoàn toàn cho Admin/Staff.
- **Phân quyền 4 tầng Zero-Leak**: `sorateam.player.*`, `sorateam.staff.*` (chỉ xem cho Helper), `sorateam.admin.*`, `sorateam.bypass.*` (mặc định `false` ngay cả với OP).
- **Lộ trình nâng cấp Bang Lv.1 → Lv.10 (Progressive GUI Unlock)**:
  - Tạo bang tốn **1,000,000$**, khởi đầu chỉ mở Chat Bang + Thành viên + Quỹ + Chiêu mộ + Top + PvP GUI + `/teamchien`.
  - Lv.2–5 góp **Money + Nông sản/Thực phẩm**: mở khóa Home, Nhiệm vụ Ngày/Tuần, Warp, Đất Bang (Team Claim), Đồng minh, **Đồng phục Giáp Trim chung (Lv.5)** và Chiêu mộ nổi bật.
  - Lv.6–10 góp **Money + Coin (PlayerPoints) + Giáp/Công cụ Kim Cương & Netherite nguyên zin** (100% độ bền, không enchant, không PDC/đồ VIP): mở khóa **Kho Bang Chung (PV 54 ô/trang)** với cổng mở khóa **10 Coin/trang**, phân quyền theo cấp bậc và Nhật ký kho.
- **GUI chuẩn Java + Bedrock**: Không dùng kính trang trí filler, thao tác 1 chạm, nhập liệu qua chat (không dùng AnvilGUI/Sign), bấm vào đầu người chơi để xem Hồ sơ thành viên (Giờ online, Kill, Money/Coin góp, Điểm đánh giá) + Thăng/Hạ/Chuyển chủ/Kick.
- **Team Chiến `/teamchien`**: Ghép trận cân bằng, đếm ngược chuẩn bị 10 phút qua BossBar, tự tìm tọa độ RTP an toàn tránh spawn/GriefPrevention/Team Claim, tắt `/fly` & Elytra & lệnh TP, biên đấu trường ảo 150 block, tính điểm kỹ năng/bounty/assist/MVP, xử phạt thoát trận và **Kho Lưu Trữ Lịch Sử Chiến**.
- **Đất Bang (Team Claim)**: Bản đồ 5×5 1 chạm, ép chunk liền kề, chặn chồng lấn GriefPrevention, chặn piston/nước/nổ từ bên ngoài nhưng giữ nguyên Hopper & Allay bên trong.
- **API & PlaceholderAPI**: Đầy đủ `%sorateam_*%`, `SoraTeamAPI` qua Bukkit `ServicesManager`, và 7 Custom Bukkit Events.

## Hướng dẫn biên dịch (Termux / Linux với Java 25)

```bash
cd SoraTeam
mvn clean package
```

File `.jar` sau khi build sẽ nằm tại `target/SoraTeam-1.0.0.jar`. Copy vào thư mục `plugins/` của máy chủ Leaf/Paper 26.2 và khởi động lại.

## Tài liệu kèm theo

- `WIKI.md`: Hướng dẫn lệnh, phân quyền LuckPerms, PlaceholderAPI và Developer Java API.
- `SORATEAM_SPEC.md`: Đặc tả kiến trúc kỹ thuật và cấu trúc cơ sở dữ liệu SQLite WAL.
