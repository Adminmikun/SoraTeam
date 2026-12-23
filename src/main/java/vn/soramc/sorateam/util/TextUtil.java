package vn.soramc.sorateam.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class TextUtil {
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('&')
            .hexColors()
            .useUnusualXRepeatedCharacterHexFormat()
            .build();

    private static final Pattern LEGACY_COLOR_PATTERN = Pattern.compile("(?i)[&§][0-9a-fk-orx]");
    private static final Pattern HEX_AMP_PATTERN = Pattern.compile("(?i)&#[0-9a-f]{6}");
    private static final Pattern MINIMESSAGE_TAG_PATTERN = Pattern.compile("<[^>]+>");
    private static final Pattern ZERO_WIDTH_PATTERN = Pattern.compile("[\\u200B-\\u200F\\uFEFF\\u2060]");
    private static final ThreadLocal<DecimalFormat> MONEY_FMT = ThreadLocal.withInitial(
            () -> new DecimalFormat("#,###.##", DecimalFormatSymbols.getInstance(Locale.US)));
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    public static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private TextUtil() {}

    public static Component color(String text) {
        if (text == null || text.isEmpty()) {
            return Component.empty();
        }
        return LEGACY.deserialize(text).decoration(TextDecoration.ITALIC, false);
    }

    public static List<Component> colorList(List<String> lines) {
        return lines.stream().map(TextUtil::color).toList();
    }

    /**
     * Xóa sạch mã màu legacy (&, §), hex (&#RRGGBB), MiniMessage tag (<...>)
     * và ký tự Unicode tàng hình (zero-width) để chống bypass bộ lọc tên cấm / color injection.
     */
    public static String stripAllColors(String input) {
        if (input == null) return "";
        String s = MINIMESSAGE_TAG_PATTERN.matcher(input).replaceAll("");
        s = HEX_AMP_PATTERN.matcher(s).replaceAll("");
        s = LEGACY_COLOR_PATTERN.matcher(s).replaceAll("");
        s = ZERO_WIDTH_PATTERN.matcher(s).replaceAll("");
        return s.trim();
    }

    public static String formatMoney(double amount) {
        if (!Double.isFinite(amount)) return "0";
        DecimalFormat fmt = MONEY_FMT.get();
        if (amount >= 1_000_000_000) return fmt.format(amount / 1_000_000_000.0) + "B";
        if (amount >= 1_000_000) return fmt.format(amount / 1_000_000.0) + "M";
        if (amount >= 1_000) return fmt.format(amount / 1_000.0) + "K";
        return fmt.format(amount);
    }

    public static String formatMoneyExact(double amount) {
        if (!Double.isFinite(amount)) return "0";
        return MONEY_FMT.get().format(amount);
    }

    public static String formatTimeVN(long epochMillis) {
        return TIME_FMT.format(Instant.ofEpochMilli(epochMillis).atZone(VN_ZONE));
    }

    public static LocalDate todayVN() {
        return LocalDate.now(VN_ZONE);
    }

    public static String formatDuration(long totalSeconds) {
        long hours = totalSeconds / 3600;
        long mins = (totalSeconds % 3600) / 60;
        if (hours > 0) return hours + "h " + mins + "m";
        return mins + "m";
    }
}
