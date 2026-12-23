# SoraTeam Wiki — Lệnh, Phân Quyền & API

## 1. Danh sách lệnh

### Người chơi (`/team`, `/banghoi`, `/bh`, `/sorateam`)
- `/team` hoặc `/banghoi`: Mở giao diện GUI Bang Hội.
- `/team tao <tên>`: Tạo bang mới (phí `1,000,000$`).
- `/team vao <tên>` | `/team vaonhanh`: Xin vào bang hoặc tự động vào bang đang mở tuyển nhanh.
- `/team chat [nội dung]`: Bật/tắt chế độ Chat Bang hoặc gửi tin nhắn nhanh.
- `/team moi <tên>` | `/team kick <tên>` | `/team roi`: Quản lý thành viên.
- `/team home` | `/team sethome`: Về / đặt Home Bang (từ Lv.2).
- `/team warp [tên]` | `/team setwarp <tên>` | `/team delwarp <tên>`: Điểm dịch chuyển Bang (từ Lv.3).
- `/team bank <nap|rut> <số_tiền>` | `/team nangcap`: Quỹ Bang và giao diện nâng cấp.
- `/team kho [trang]`: Mở Kho Bang Chung 54 ô/trang (từ Lv.6, mở bằng 10 Coin/trang).
- `/team claim` | `/team unclaim` | `/team map`: Chiếm / bỏ đất Bang và Bản đồ 5×5 (từ Lv.3).
- `/team nhiemvu`: Xem Nhiệm vụ Ngày (Lv.2+) và Tuần (Lv.3+), tự reset 00:00 `UTC+7`.
- `/team giap`: Tùy chỉnh và áp dụng Đồng phục Giáp Trim Bang (từ Lv.5).
- `/team doiten <tên_mới>`: Đổi tên Bang (Chủ Bang, phí `500,000$`, cooldown 24h).
- `/team chieumo [loa]`: Quản lý chiêu mộ kiểu Free Fire và phát loa tuyển thành viên.
- `/team dongminh <moi|chapnhan|huy> <tên_bang>`: Quản lý Đồng minh (từ Lv.4).
- `/team top [overall|building|farming|economy|war]`: Xem Bảng Xếp Hạng.
- `/team giaitan`: Giải tán Bang (yêu cầu rút sạch Kho Bang trước).

### Team Chiến (`/teamchien`, `/bhchien`)
- `/teamchien`: Mở giao diện Team Chiến.
- `/teamchien timtran`: Đưa bang vào hàng chờ ghép trận.
- `/teamchien huy`: Rời hàng chờ.
- `/teamchien thamgia`: Đăng ký / hủy đăng ký vào đội hình ra trận.
- `/teamchien lichsu`: Xem kho lưu trữ 10 trận gần nhất.

### Admin & Staff (`/teamadmin`, `/bhadmin`, `/sorateamadmin`)
- `/teamadmin info <tên_bang>` (`sorateam.staff.info` / `sorateam.admin.use`): Xem thông tin chi tiết bang.
- `/teamadmin vault <tên_bang> <trang>` (`sorateam.staff.vault.view` chỉ xem / `sorateam.admin.vault.modify` chỉnh sửa).
- `/teamadmin chatspy` (`sorateam.staff.chatspy`): Bật/tắt theo dõi Chat Bang.
- `/teamadmin reload` (`sorateam.admin.reload`): Tải lại toàn bộ file YAML.
- `/teamadmin setlevel <bang> <1-10>` (`sorateam.admin.manage`): Đặt cấp độ bang.
- `/teamadmin disband <bang>` (`sorateam.admin.manage`): Cưỡng chế giải tán bang.
- `/teamadmin migrate` (`sorateam.admin.migrate`): Kiểm tra/nhập dữ liệu từ ClansPlus.

## 2. Cấu hình LuckPerms khuyến nghị (SoraMC)

- Nhóm `default`: đã tự có `sorateam.player.default` (không cần cấp thêm, không lẫn quyền admin).
- Nhóm `helper`:
  ```
  lp group helper permission set sorateam.staff.default true
  ```
- Nhóm `admin`:
  ```
  lp group admin permission set sorateam.admin.all true
  ```
- Quyền bypass (chỉ cấp tạm khi cần): `sorateam.bypass.claim`, `sorateam.bypass.cooldown`.

## 3. PlaceholderAPI (`%sorateam_*%`)

- `%sorateam_has_team%`, `%sorateam_name%`, `%sorateam_level%`, `%sorateam_rank%`
- `%sorateam_members_count%`, `%sorateam_members_max%`, `%sorateam_members_online%`
- `%sorateam_bank%`, `%sorateam_bank_raw%`, `%sorateam_claims%`, `%sorateam_claims_max%`
- `%sorateam_score_overall%`, `%sorateam_score_building%`, `%sorateam_score_farming%`, `%sorateam_score_economy%`, `%sorateam_score_war%`
- `%sorateam_war_wins%`, `%sorateam_war_losses%`, `%sorateam_war_winrate%`, `%sorateam_war_streak%`, `%sorateam_war_status%`
- `%sorateam_member_rating%`, `%sorateam_member_kills%`, `%sorateam_member_online_hours%`
- `%sorateam_top_<overall|building|farming|economy|war>_<1-10>_name%`
- `%sorateam_top_<overall|building|farming|economy|war>_<1-10>_score%`

## 4. Developer Java API

```java
SoraTeamAPI api = Bukkit.getServicesManager().load(SoraTeamAPI.class);
if (api != null) {
    api.getTeamByPlayer(player.getUniqueId()).ifPresent(team -> {
        String name = team.name();
        int level = team.level();
    });
}
```

Các Custom Bukkit Events trong `vn.soramc.sorateam.api.SoraTeamEvents`:
`SoraTeamCreateEvent`, `SoraTeamDisbandEvent`, `SoraTeamRenameEvent`, `SoraTeamLevelUpEvent`, `SoraTeamContributeEvent`, `SoraTeamClaimEvent`, `SoraTeamWarEndEvent`.
