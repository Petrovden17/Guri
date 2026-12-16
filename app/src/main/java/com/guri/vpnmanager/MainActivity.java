package com.guri.vpnmanager;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    private static final String PREFS = "guri_finder";
    private static final String SAVED = "found_subscriptions";
    private static final int BG = Color.rgb(12, 16, 25);
    private static final int PANEL = Color.rgb(25, 33, 47);
    private static final int ACCENT = Color.rgb(82, 148, 255);
    private static final Pattern CONFIG = Pattern.compile("(?i)(happ://add/[^\\s\\\"'<>]+|vless://[^\\s\\\"'<>]+|vmess://[^\\s\\\"'<>]+|trojan://[^\\s\\\"'<>]+|ss://[^\\s\\\"'<>]+|socks://[^\\s\\\"'<>]+)");
    private static final Pattern WEB = Pattern.compile("https?://[^\\s\\\"'<>]+", Pattern.CASE_INSENSITIVE);
    private static final String CHANNEL = "PROXY_ZAWR";
    // Preserve the complete Telegram source URL exactly as supplied.
    private static final String TELEGRAM_SOURCE_URL = "https://t.me/PROXY_ZAWR/7099";
    private static final long SOURCE_POST_ID = 7099L;
    private static final Pattern POST_ID = Pattern.compile("(?i)PROXY_ZAWR/(\\d+)");
    private static final Pattern MESSAGE_TEXT = Pattern.compile("(?is)<div[^>]*class=[\\\"'][^\\\"']*tgme_widget_message_text[^\\\"']*[\\\"'][^>]*>(.*?)</div>");

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private LinearLayout results;
    private TextView status;
    private Button scanButton;
    private final LinkedHashSet<String> found = new LinkedHashSet<>();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        found.addAll(prefs.getStringSet(SAVED, Collections.emptySet()));
        drawUi();
        renderResults();
        handleIncoming(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncoming(intent);
    }

    @Override protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    private void drawUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(28), dp(20), dp(28));
        root.setBackgroundColor(BG);
        scroll.addView(root);

        TextView logo = text("GURI", 30, Color.WHITE, true);
        logo.setLetterSpacing(0.16f);
        root.addView(logo);
        root.addView(text("Автоматический поиск VPN-подписок · версия 7.2.0", 15, Color.LTGRAY, false));
        root.addView(text("Ищет подписки в Telegram по ссылке https://t.me/PROXY_ZAWR/7099. Для доступа используй свой включённый VPN — GURI не создаёт собственный туннель.", 13, Color.LTGRAY, false), spaced());

        scanButton = button("НАЙТИ ПОДПИСКИ АВТОМАТИЧЕСКИ", false);
        scanButton.setOnClickListener(v -> startScan());
        root.addView(scanButton, spaced());

        Button importAll = button("Передать все найденные в VPN-приложение", false);
        importAll.setOnClickListener(v -> chooseTarget());
        root.addView(importAll, spaced());

        status = text("Готово к поиску. Нажми кнопку автоматического поиска.", 13, Color.rgb(170, 195, 230), false);
        status.setPadding(0, dp(12), 0, dp(16));
        root.addView(status);

        View line = new View(this);
        line.setBackgroundColor(Color.rgb(48, 60, 80));
        root.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));

        root.addView(text("НАЙДЕННЫЕ ПОДПИСКИ", 17, Color.WHITE, true), spaced());
        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        root.addView(results);

        TextView note = text("GURI использует сетевое подключение телефона, включая уже включённый внешний VPN. Найденные ссылки можно передать в установленное VPN-приложение.", 11, Color.GRAY, false);
        note.setPadding(0, dp(22), 0, 0);
        root.addView(note);
        setContentView(scroll);
    }

    private void startScan() {
        scanButton.setEnabled(false);
        setStatus("Открываем исходную ссылку " + TELEGRAM_SOURCE_URL + " через текущее подключение телефона…");
        worker.execute(() -> {
            LinkedHashSet<String> batch = new LinkedHashSet<>();
            int pages = 0;
            long oldestSeen = Long.MAX_VALUE;
            String problem = null;
            String lastEndpoint = "";
            try {
                // Telegram public post previews use /s/<channel>/<message>, not the
                // ordinary app deep-link URL. Keep the original URL intact for the user.
                String[] anchorEndpoints = {
                    "https://t.me/s/" + CHANNEL + "/" + SOURCE_POST_ID + "?embed=1&mode=tme",
                    "https://t.me/s/" + CHANNEL + "/" + SOURCE_POST_ID + "?embed=1",
                    "https://telegram.me/s/" + CHANNEL + "/" + SOURCE_POST_ID + "?embed=1",
                    TELEGRAM_SOURCE_URL + "?embed=1&mode=tme"
                };
                String anchor = null;
                StringBuilder details = new StringBuilder();
                for (String endpoint : anchorEndpoints) {
                    lastEndpoint = endpoint;
                    try {
                        String candidate = get(endpoint, 25000);
                        collectTelegramMessages(candidate, batch);
                        if (hasTelegramPost(candidate, SOURCE_POST_ID) || hasTelegramMessages(candidate)) {
                            anchor = candidate;
                            break;
                        }
                        details.append(hostSummary(candidate)).append(" ");
                    } catch (Exception ex) {
                        details.append(ex.getMessage()).append(". ");
                    }
                }

                // Also inspect the channel's public preview feed. This is separate
                // from the exact post URL above: the post is the entry point, while
                // the channel feed contains the surrounding/newer channel messages.
                String[] feedEndpoints = {
                    "https://t.me/s/" + CHANNEL,
                    "https://telegram.me/s/" + CHANNEL,
                    "https://t.me/s/" + CHANNEL + "?before=9999999999"
                };
                String page = null;
                for (String endpoint : feedEndpoints) {
                    lastEndpoint = endpoint;
                    try {
                        String candidate = get(endpoint, 25000);
                        collectTelegramMessages(candidate, batch);
                        if (hasTelegramMessages(candidate) || findOldestPostId(candidate) != Long.MAX_VALUE) {
                            page = candidate;
                            break;
                        }
                        details.append(hostSummary(candidate)).append(" ");
                    } catch (Exception ex) {
                        details.append(ex.getMessage()).append(". ");
                    }
                }
                if (page == null && anchor != null) {
                    // The linked post itself is still useful even if Telegram
                    // refuses to expose the full channel feed.
                    page = anchor;
                    pages = 1;
                }
                if (page == null && batch.isEmpty()) {
                    problem = "Не удалось получить исходную публикацию и публичную ленту Telegram. " + details.toString().trim()
                        + "Проверь, что GURI не исключён из списка приложений твоего VPN.";
                } else {
                    while (page != null && pages < 250 && oldestSeen > SOURCE_POST_ID
                            && !Thread.currentThread().isInterrupted()) {
                        pages++;
                        collectTelegramMessages(page, batch);
                        long oldest = findOldestPostId(page);
                        if (oldest == Long.MAX_VALUE) {
                            problem = "Не удалось распознать номера сообщений в ответе Telegram. " + hostSummary(page);
                            break;
                        }
                        oldestSeen = Math.min(oldestSeen, oldest);
                        if (oldest <= SOURCE_POST_ID) break;
                        String nextUrl = "https://t.me/s/" + CHANNEL + "?before=" + oldest;
                        lastEndpoint = nextUrl;
                        String next;
                        try {
                            next = get(nextUrl, 20000);
                            if (findOldestPostId(next) == Long.MAX_VALUE) {
                                next = get("https://telegram.me/s/" + CHANNEL + "?before=" + oldest, 20000);
                            }
                        } catch (Exception ex) {
                            problem = "Ошибка загрузки следующей страницы: " + ex.getMessage();
                            break;
                        }
                        if (findOldestPostId(next) == Long.MAX_VALUE) {
                            problem = "Telegram перестал отдавать ленту при переходе к старым сообщениям. " + hostSummary(next);
                            break;
                        }
                        page = next;
                        publishStatus("Проверено страниц: " + pages + ". Найдено ссылок: " + batch.size() + "…");
                    }
                    if (pages >= 250 && oldestSeen > SOURCE_POST_ID) {
                        problem = "Достигнут предел проверки 250 страниц. Запусти поиск ещё раз позже.";
                    }
                }
            } catch (Exception ex) {
                problem = "Ошибка чтения Telegram: " + ex.getMessage()
                    + ". Проверь, что GURI проходит через твой внешний VPN.";
            }

            synchronized (found) {
                found.addAll(batch);
                prefs.edit().putStringSet(SAVED, new LinkedHashSet<>(found)).apply();
            }
            final long oldestResult = oldestSeen;
            final int checked = pages;
            final String problemResult = problem;
            final String endpointResult = lastEndpoint;
            runOnUiThread(() -> {
                scanButton.setEnabled(true);
                renderResults();
                if (batch.isEmpty() && problemResult != null) {
                    setStatus(problemResult + " Страниц проверено: " + checked
                        + (endpointResult.isEmpty() ? "" : ". Последний адрес: " + endpointResult));
                } else if (batch.isEmpty()) {
                    setStatus("В доступной истории после " + TELEGRAM_SOURCE_URL
                        + " подписки не обнаружены. Страниц проверено: " + checked
                        + (oldestResult == Long.MAX_VALUE ? "." : ". Дошли до сообщения №" + oldestResult + "."));
                } else {
                    setStatus("Найдено ссылок: " + batch.size() + ". Всего сохранено: " + found.size()
                        + ". Проверено страниц: " + checked + (problemResult == null ? "." : ". " + problemResult));
                }
            });
        });
    }

    private boolean hasTelegramMessages(String html) {
        String decoded = htmlDecode(html).toLowerCase();
        return decoded.contains("tgme_widget_message") || decoded.contains("tgme_widget_message_text");
    }

    private boolean hasTelegramPost(String html, long postId) {
        String decoded = htmlDecode(html);
        return decoded.contains(CHANNEL + "/" + postId)
            && decoded.contains("tgme_widget_message");
    }

    private long findOldestPostId(String html) {
        Pattern p = Pattern.compile("(?i)(?:data-post=[\\\"']" + CHANNEL + "/|t\\.me/" + CHANNEL + "/)([0-9]+)");
        Matcher m = p.matcher(html);
        long oldest = Long.MAX_VALUE;
        while (m.find()) {
            try {
                long id = Long.parseLong(m.group(1));
                if (id > 0 && id < oldest) oldest = id;
            } catch (NumberFormatException ignored) { }
        }
        return oldest;
    }

    private String hostSummary(String html) {
        String title = "";
        Matcher m = Pattern.compile("(?is)<title[^>]*>(.*?)</title>").matcher(html);
        if (m.find()) title = htmlDecode(m.group(1)).replaceAll("\\s+", " ").trim();
        String lower = html.toLowerCase();
        String reason = lower.contains("captcha") ? "Telegram показал CAPTCHA"
            : lower.contains("too many requests") ? "Telegram ограничил частоту запросов"
            : lower.contains("tgme_widget_message") ? "получена разметка Telegram, но публикации не распознаны"
            : "получена не лента канала";
        return reason + (title.isEmpty() ? "" : " («" + title + "»)") + ", " + html.length() + " символов.";
    }

    private void collectTelegramMessages(String html, Set<String> out) {
        String decodedPage = htmlDecode(html);
        Matcher messages = MESSAGE_TEXT.matcher(decodedPage);
        while (messages.find()) {
            String block = messages.group(1);
            String plain = block.replaceAll("(?is)<[^>]+>", " ");
            plain = htmlDecode(plain).toLowerCase();
            int before = out.size();
            collectConfigs(block, out);
            Matcher links = WEB.matcher(htmlDecode(block));
            boolean subscriptionContext = plain.contains("подпис") || plain.contains("subscription")
                || plain.contains("vpn") || plain.contains("happ") || plain.contains("vless")
                || plain.contains("vmess") || plain.contains("trojan") || plain.contains("shadowsocks")
                || plain.contains("конфиг") || plain.contains("сервер") || plain.contains("ключ")
                || plain.contains("proxy");
            if (subscriptionContext) {
                while (links.find()) {
                    String link = trimLink(links.group());
                    String lower = link.toLowerCase();
                    if (!lower.contains("t.me/") && !lower.contains("telegram.me/")
                        && !lower.contains("youtube.com/") && !lower.contains("youtu.be/")) {
                        out.add(link);
                    }
                }
            }
        }
        // Some channel posts expose protocol links outside the message-text wrapper.
        collectConfigs(decodedPage, out);
    }

    private void collectConfigs(String source, Set<String> out) {
        String decoded = htmlDecode(source);
        Matcher m = CONFIG.matcher(decoded);
        while (m.find()) out.add(trimLink(m.group()));
    }

    private void collectSubscriptionWebLinks(String source, Set<String> out) {
        String decoded = htmlDecode(source);
        Matcher m = WEB.matcher(decoded);
        while (m.find()) {
            String link = trimLink(m.group());
            String lower = link.toLowerCase();
            if (lower.contains("t.me/") || lower.contains("telegram.me/") ||
                lower.contains("google.com/") || lower.contains("duckduckgo.com/") ||
                lower.contains("youtube.com/") || lower.contains("youtu.be/")) continue;
            if (lower.contains("subscribe") || lower.contains("subscription") ||
                lower.contains("sub/") || lower.contains("config") || lower.contains("vpn") ||
                lower.contains("profile") || lower.contains("api/")) out.add(link);
        }
    }

    private String get(String address, int timeout) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(timeout);
        c.setReadTimeout(timeout);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");
        c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");\n        c.setRequestProperty("Accept-Language", "en-US,en;q=0.9,ru;q=0.8");
        try {
            int code = c.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) throw new java.io.IOException("HTTP " + code);
            InputStream stream = c.getInputStream();
            if (stream == null) return "";
            BufferedReader reader = new BufferedReader(new InputStreamReader(stream, "UTF-8"));
            StringBuilder b = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null && b.length() < 1500000) b.append(line).append('\n');
            reader.close();
            return b.toString();
        } finally { c.disconnect(); }
    }

    private String htmlDecode(String value) {
        return value.replace("&amp;", "&").replace("&#x3A;", ":").replace("&#58;", ":")
            .replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">");
    }

    private String trimLink(String value) {
        return value.replaceAll("[),.;!?]+$", "");
    }


    private void chooseTarget() {
        List<ResolveInfo> apps = new ArrayList<>();
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        for (ResolveInfo r : getPackageManager().queryIntentActivities(send, 0)) {
            if (r.activityInfo != null && !r.activityInfo.packageName.equals(getPackageName())) addApp(apps, r);
        }
        Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse("happ://add/"));
        for (ResolveInfo r : getPackageManager().queryIntentActivities(view, 0)) {
            if (r.activityInfo != null && !r.activityInfo.packageName.equals(getPackageName())) addApp(apps, r);
        }
        if (apps.isEmpty()) {
            setStatus("Не найдено установленных приложений, принимающих ссылки. Установи совместимый VPN-клиент, например HAPP, v2rayNG или NekoBox.");
            return;
        }
        CharSequence[] labels = new CharSequence[apps.size()];
        for (int i = 0; i < apps.size(); i++) labels[i] = apps.get(i).loadLabel(getPackageManager());
        new AlertDialog.Builder(this).setTitle("Выбери VPN-приложение")
            .setItems(labels, (dialog, which) -> importAllTo(apps.get(which).activityInfo.packageName))
            .setNegativeButton("Отмена", null).show();
    }

    private void addApp(List<ResolveInfo> list, ResolveInfo candidate) {
        for (ResolveInfo item : list) {
            if (item.activityInfo.packageName.equals(candidate.activityInfo.packageName)) return;
        }
        list.add(candidate);
    }

    private void importAllTo(String packageName) {
        List<String> snapshot;
        synchronized (found) { snapshot = new ArrayList<>(found); }
        if (snapshot.isEmpty()) {
            setStatus("Список пуст. Сначала запусти автоматический поиск.");
            return;
        }
        int sent = 0;
        for (String link : snapshot) {
            try {
                Intent intent;
                if (link.toLowerCase().startsWith("happ://") || link.matches("(?i)^(vless|vmess|trojan|ss|socks)://.*")) {
                    intent = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
                } else {
                    intent = new Intent(Intent.ACTION_SEND);
                    intent.setType("text/plain");
                    intent.putExtra(Intent.EXTRA_TEXT, link);
                }
                intent.setPackage(packageName);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (intent.resolveActivity(getPackageManager()) != null) {
                    startActivity(intent);
                    sent++;
                }
            } catch (Exception ignored) { }
        }
        setStatus("Передано ссылок: " + sent + " из " + snapshot.size() + ". Клиент может требовать подтверждение для каждого импорта; поддержка зависит от его форматов.");
    }

    private void handleIncoming(Intent intent) {
        if (intent == null) return;
        String value = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (value == null && intent.getData() != null) value = intent.getData().toString();
        if (value == null) return;
        value = value.trim();
        if (value.toLowerCase().startsWith("vless://")) {
            synchronized (found) { found.add(value); prefs.edit().putStringSet(SAVED, new LinkedHashSet<>(found)).apply(); }
            renderResults();
            setStatus("VLESS-ссылка сохранена для передачи в твой установленный VPN-клиент.");
            return;
        }
        Matcher m = CONFIG.matcher(value);
        if (m.find()) {
            synchronized (found) {
                found.add(trimLink(m.group()));
                prefs.edit().putStringSet(SAVED, new LinkedHashSet<>(found)).apply();
            }
            renderResults();
            setStatus("Ссылка получена и сохранена.");
        }
    }

    private void renderResults() {
        if (results == null) return;
        results.removeAllViews();
        List<String> list;
        synchronized (found) { list = new ArrayList<>(found); }
        Collections.sort(list);
        if (list.isEmpty()) {
            results.addView(text("Пока ничего не найдено. Запусти автоматический поиск.", 13, Color.LTGRAY, false));
            return;
        }
        for (String link : list) {
            TextView item = text(link, 12, Color.WHITE, false);
            item.setPadding(dp(12), dp(12), dp(12), dp(12));
            item.setBackgroundColor(PANEL);
            LinearLayout.LayoutParams p = spaced();
            results.addView(item, p);
        }
    }

    private void publishStatus(String value) {
        runOnUiThread(() -> setStatus(value));
    }

    private void setStatus(String value) {
        if (status != null) status.setText(value);
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setLineSpacing(dp(2), 1f);
        return t;
    }

    private Button button(String value, boolean primary) {
        Button b = new Button(this);
        b.setText(value);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(primary ? ACCENT : Color.rgb(48, 65, 91)));
        return b;
    }

    private LinearLayout.LayoutParams spaced() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(0, dp(7), 0, dp(7));
        return p;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
