package vn.soramc.sorateam.hook;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.logging.Logger;

public class DiscordWebhookHook {
    private volatile String webhookUrl;
    private final HttpClient client;
    private final Logger logger;

    public DiscordWebhookHook(Logger logger) {
        this.logger = logger;
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    public void setWebhookUrl(String url) {
        this.webhookUrl = url == null ? "" : url.trim();
    }

    public void sendEmbedAsync(String title, String description, int colorHex) {
        String url = this.webhookUrl;
        if (url == null || url.isEmpty() || !url.startsWith("https://")) return;

        String payload = "{\"embeds\":[{\"title\":\"" + escapeJson(title)
                + "\",\"description\":\"" + escapeJson(description)
                + "\",\"color\":" + colorHex + "}]}";

        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException ex) {
            logger.warning("URL Discord Webhook SoraTeam không hợp lệ: " + ex.getMessage());
            return;
        }

        HttpRequest req = HttpRequest.newBuilder()
                .uri(uri)
                .timeout(Duration.ofSeconds(6))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();

        client.sendAsync(req, HttpResponse.BodyHandlers.discarding())
                .exceptionally(ex -> {
                    logger.warning("Không gửi được Discord Webhook SoraTeam: " + ex.getMessage());
                    return null;
                });
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c >= 0x20) sb.append(c);
                }
            }
        }
        return sb.toString();
    }
}
