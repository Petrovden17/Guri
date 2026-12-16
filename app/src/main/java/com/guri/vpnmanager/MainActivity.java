package com.guri.vpnmanager;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.net.VpnService;
import android.os.Build;
import android.widget.EditText;
import android.content.ClipData;
import android.content.ClipboardManager;
import org.json.JSONArray;
import org.json.JSONObject;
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
    private static final String VLESS_PREF = "bootstrap_vless";
    private static final int VPN_REQUEST = 7110;
    private static final int BG = Color.rgb(12, 16, 25);
    private static final int PANEL = Color.rgb(25, 33, 47);
    private static final int ACCENT = Color.rgb(82, 148, 255);
    private static final Pattern CONFIG = Pattern.compile("(?i)(happ://add/[^\\s\\\"'<>]+|vless://[^\\s\\\"'<>]+|vmess://[^\\s\\\"'<>]+|trojan://[^\\s\\\"'<>]+|ss://[^\\s\\\"'<>]+|socks://[^\\s\\\"'<>]+)");
    private static final Pattern WEB = Pattern.compile("https?://[^\\s\\\"'<>]+", Pattern.CASE_INSENSITIVE);
    private static final String CHANNEL = "PROXY_ZAWR";
    // Preserve the complete Telegram source URL exactly as supplied.
    private static final String TELEGRAM_SOURCE_URL = "https://t.me/PROXY_ZAWR/7099";
    private static final long SOURCE_POST_ID = 7099L;
    private static final String[] PUBLIC_VLESS_FEEDS = {
        "https://raw.githubusercontent.com/Au1rxx/free-vpn-subscriptions/main/output/v2ray-base64.txt",
        "https://raw.githubusercontent.com/mehrtat/vless-collector/main/vless.txt",
        "https://raw.githubusercontent.com/morpheusadam/v2ray-config/main/subs/bundles/lite.txt"
    };
    private static final int MAX_VLESS_NODES = 30;
    private static final Pattern POST_ID = Pattern.compile("(?i)PROXY_ZAWR/(\\d+)");
    private static final Pattern MESSAGE_TEXT = Pattern.compile("(?is)<div[^>]*class=[\\\"'][^\\\"']*tgme_widget_message_text[^\\\"']*[\\\"'][^>]*>(.*?)</div>");

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private LinearLayout results;
    private TextView status;
    private Button scanButton;
    private Button vpnButton;
    private boolean vpnConnected = false;
    private boolean vpnReceiverRegistered = false;
    private String pendingVlessUri;
    private final LinkedHashSet<String> found = new LinkedHashSet<>();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        found.addAll(prefs.getStringSet(SAVED, Collections.emptySet()));
        drawUi();
        renderResults();
        registerVpnReceiver();
        handleIncoming(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncoming(intent);
    }

    @Override protected void onDestroy() {
        worker.shutdownNow();
        if (vpnReceiverRegistered) { try { unregisterReceiver(vpnReceiver); } catch (Exception ignored) { } }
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
        root.addView(text("Автоматический поиск VPN-подписок · версия 6.2.2", 15, Color.LTGRAY, false));
        root.addView(text("Использует ссылку https://t.me/PROXY_ZAWR/7099 как исходную точку и проверяет новые сообщения канала. Ничего вводить вручную не нужно.", 13, Color.LTGRAY, false), spaced());

        vpnButton = button("ПОДКЛЮЧИТЬ ВСТРОЕННЫЙ VPN", true);
        vpnButton.setOnClickListener(v -> connectBuiltInVpn());
        root.addView(vpnButton, spaced());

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

        TextView note = text("Источник поиска: публичная лента Telegram @PROXY_ZAWR. Если Telegram ограничивает выдачу или канал закрыт, приложение не сможет прочитать сообщения. Импорт зависит от возможностей выбранного VPN-клиента.", 11, Color.GRAY, false);
        note.setPadding(0, dp(22), 0, 0);
        root.addView(note);
        setContentView(scroll);
    }

        private void verifyTunnelThenScan() {
        worker.execute(() -> {
            String problem = "Telegram не ответил";
            // urltest checks the same Telegram host, so unhealthy routes are removed
            // and sing-box can select another VLESS outbound from the pool.
            for (int attempt = 1; attempt <= 6; attempt++) {
                HttpURLConnection c = null;
                try {
                    Thread.sleep(attempt == 1 ? 8000 : 10000);
                    c = (HttpURLConnection) new URL("https://t.me/PROXY_ZAWR/7099").openConnection();
                    c.setConnectTimeout(12000);
                    c.setReadTimeout(12000);
                    c.setInstanceFollowRedirects(true);
                    c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36");
                    int code = c.getResponseCode();
                    // Telegram may redirect the public post URL; any HTTP response proves
                    // DNS, TLS and the selected VPN route reached Telegram's edge.
                    if (code >= 200 && code < 500) {
                        runOnUiThread(() -> {
                            setStatus("Проверка пройдена: Telegram доступен через VPN. Ищу подписки в канале…");
                            startScan();
                        });
                        return;
                    }
                    problem = "Telegram вернул HTTP " + code;
                } catch (Exception e) {
                    problem = e.getClass().getSimpleName() + ": " + e.getMessage();
                } finally {
                    if (c != null) c.disconnect();
                }
                final int currentAttempt = attempt;
                final String currentProblem = problem;
                publishStatus("Telegram пока недоступен (" + currentAttempt + "/6): " + currentProblem
                    + ". Проверяю другие VPN-маршруты…");
            }
            final String detail = problem;
            runOnUiThread(() -> setStatus("Не удалось достучаться до Telegram через доступные VPN-маршруты: "
                + detail + ". Проверь подключение к интернету или обнови список серверов."));
        });
    }

private void startScan() {
        if (!vpnConnected) {
            setStatus("Сначала подключи встроенный VPN. Поиск Telegram без туннеля не запускается.");
            connectBuiltInVpn();
            return;
        }
        scanButton.setEnabled(false);
        setStatus("Открываем исходную ссылку https://t.me/PROXY_ZAWR/7099 и проверяем сообщения канала…");
        worker.execute(() -> {
            LinkedHashSet<String> batch = new LinkedHashSet<>();
            int pages = 0;
            long oldestSeen = Long.MAX_VALUE;
            String scanProblem = null;
            try {
                String sourcePage = get(TELEGRAM_SOURCE_URL, 15000);
                collectTelegramMessages(sourcePage, batch);
                String page = get("https://t.me/s/" + CHANNEL, 15000);
                while (page != null && !page.isEmpty() && pages < 500 && oldestSeen > SOURCE_POST_ID && !Thread.currentThread().isInterrupted()) {
                    pages++;
                    collectTelegramMessages(page, batch);
                    Matcher ids = POST_ID.matcher(page);
                    long oldestOnPage = Long.MAX_VALUE;
                    while (ids.find()) {
                        try {
                            long id = Long.parseLong(ids.group(1));
                            if (id < oldestOnPage) oldestOnPage = id;
                        } catch (NumberFormatException ignored) { }
                    }
                    if (oldestOnPage == Long.MAX_VALUE) {
                        scanProblem = "Telegram ответил страницей, но номера публикаций @"+CHANNEL+" не найдены (размер ответа: "+page.length()+" символов). Возможно, вместо ленты пришла заглушка или страница ограничения. Поиск остановлен.";
                        publishStatus(scanProblem);
                        break;
                    }
                    oldestSeen = Math.min(oldestSeen, oldestOnPage);
                    if (oldestOnPage <= SOURCE_POST_ID) break;
                    publishStatus("Канал @" + CHANNEL + ": проверено страниц " + pages + ", найдено ссылок " + batch.size() + "…");
                    page = get("https://t.me/s/" + CHANNEL + "?before=" + oldestOnPage, 15000);
                }
            } catch (Exception e) {
                scanProblem = "Ошибка чтения Telegram: " + e.getMessage() + ". Проверь доступ к t.me.";
                publishStatus(scanProblem);
            }

            synchronized (found) {
                found.addAll(batch);
                prefs.edit().putStringSet(SAVED, new LinkedHashSet<>(found)).apply();
            }
            final long oldest = oldestSeen;
            final int pagesChecked = pages;
            final String problemForUi = scanProblem;
            runOnUiThread(() -> {
                scanButton.setEnabled(true);
                renderResults();
                if (batch.isEmpty() && problemForUi != null) {
                    setStatus(problemForUi + " Проверено страниц: " + pagesChecked + ".");
                } else if (batch.isEmpty()) {
                    setStatus("По ссылке " + TELEGRAM_SOURCE_URL + " и сообщениям канала @" + CHANNEL + " ссылки подписок не обнаружены. Проверено страниц: " + pagesChecked
                        + (oldest == Long.MAX_VALUE ? "." : ", самая старая публикация: " + oldest + ".")
                        + (pagesChecked >= 500 ? " Достигнут предел проверки в 500 страниц." : " Проверена доступная история канала."));
                } else {
                    setStatus("Готово: найдено новых ссылок " + batch.size() + ", всего сохранено " + found.size()
                        + ". Проверена доступная часть истории канала.");
                }
            });
        });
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
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36");
        c.setRequestProperty("Accept", "text/html,text/plain,*/*");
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


    private final BroadcastReceiver vpnReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String state = intent.getStringExtra(GuriVpnService.EXTRA_STATUS);
            String error = intent.getStringExtra(GuriVpnService.EXTRA_ERROR);
            if ("connected".equals(state)) {
                vpnConnected = true;
                vpnButton.setText("ОТКЛЮЧИТЬ ВСТРОЕННЫЙ VPN");
                setStatus("VPN-туннель запущен. Проверяю выход в интернет через выбранный сервер…");
                verifyTunnelThenScan();
            } else if ("error".equals(state)) {
                vpnConnected = false;
                vpnButton.setText("ПОДКЛЮЧИТЬ ВСТРОЕННЫЙ VPN");
                setStatus("Не удалось подключить VPN: " + error);
            } else if ("disconnected".equals(state)) {
                vpnConnected = false;
                vpnButton.setText("ПОДКЛЮЧИТЬ ВСТРОЕННЫЙ VPN");
                setStatus("Встроенный VPN отключён.");
            }
        }
    };

    private void registerVpnReceiver() {
        IntentFilter filter = new IntentFilter(GuriVpnService.ACTION_STATUS);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(vpnReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(vpnReceiver, filter);
        vpnReceiverRegistered = true;
    }

    private void connectBuiltInVpn() {
        if (vpnConnected) {
            Intent stop = new Intent(this, GuriVpnService.class).setAction(GuriVpnService.ACTION_DISCONNECT);
            startService(stop);
            return;
        }
        prepareServerPoolAndConnect();
    }

    private void prepareServerPoolAndConnect() {
        vpnButton.setEnabled(false);
        setStatus("Загружаю пул VPN-серверов и подготавливаю автоматический выбор…");
        worker.execute(() -> {
            List<String> nodes = new ArrayList<>();
            String own = prefs.getString(VLESS_PREF, "").trim();
            if (!own.isEmpty()) nodes.add(own);
            // Bundled snapshot lets GURI bootstrap even when public subscription hosts are blocked.
            try (BufferedReader fallback = new BufferedReader(new InputStreamReader(
                    getAssets().open("public_vless_fallback.txt"), java.nio.charset.StandardCharsets.UTF_8))) {
                String line;
                int bundled = 0;
                while ((line = fallback.readLine()) != null && bundled < 10 && nodes.size() < MAX_VLESS_NODES) {
                    line = line.trim();
                    if (line.regionMatches(true, 0, "vless://", 0, 8) && !nodes.contains(line)) {
                        nodes.add(line);
                        bundled++;
                    }
                }
                android.util.Log.i("GuriVPN", "Loaded " + bundled + " bundled fallback VLESS nodes");
            } catch (Exception e) {
                android.util.Log.w("GuriVPN", "Bundled fallback list unavailable: " + e.getMessage());
            }
            String feedError = null;
            for (int source = 0; source < PUBLIC_VLESS_FEEDS.length && nodes.size() < MAX_VLESS_NODES; source++) {
                try {
                    String feed = get(PUBLIC_VLESS_FEEDS[source], 25000);
                    if (source == 0) {
                        String encoded = feed.replaceAll("\\s+", "");
                        byte[] decoded = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT);
                        feed = new String(decoded, java.nio.charset.StandardCharsets.UTF_8);
                    }
                    Matcher matcher = CONFIG.matcher(feed);
                    int sourceAdded = 0;
                    while (matcher.find() && nodes.size() < MAX_VLESS_NODES && sourceAdded < 10) {
                        String link = trimLink(matcher.group());
                        if (link.regionMatches(true, 0, "vless://", 0, 8) && !nodes.contains(link)) {
                            nodes.add(link);
                            sourceAdded++;
                        }
                    }
                    android.util.Log.i("GuriVPN", "Source " + source + " supplied " + sourceAdded + " VLESS nodes");
                } catch (Exception e) {
                    feedError = e.getMessage();
                    android.util.Log.w("GuriVPN", "Subscription source " + source + " unavailable: " + e.getMessage());
                }
            }
            if (nodes.isEmpty()) {
                final String error = feedError;
                runOnUiThread(() -> {
                    vpnButton.setEnabled(true);
                    setStatus("Не удалось загрузить публичный пул серверов" +
                        (error == null ? "." : ": " + error) + " Проверь интернет или добавь свою VLESS-ссылку.");
                    showVlessImportDialog();
                });
                return;
            }
            try {
                String config = buildSingBoxConfig(nodes);
                runOnUiThread(() -> {
                    vpnButton.setEnabled(true);
                    setStatus("Подготовлено серверов: " + nodes.size() + ". Запускаю sing-box и проверку доступности…");
                    requestVpnPermissionForConfig(config);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    vpnButton.setEnabled(true);
                    setStatus("Не удалось подготовить пул серверов: " + e.getMessage());
                });
            }
        });
    }

    private void showVlessImportDialog() {
        EditText input = new EditText(this);
        input.setHint("vless://…");
        input.setSingleLine(false);
        input.setMinLines(3);
        input.setTextSize(12);
        try {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            ClipData clip = clipboard == null ? null : clipboard.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) {
                CharSequence text = clip.getItemAt(0).coerceToText(this);
                if (text != null && text.toString().trim().toLowerCase().startsWith("vless://")) input.setText(text);
            }
        } catch (Exception ignored) { }
        new AlertDialog.Builder(this).setTitle("Импорт стартового VLESS-сервера")
            .setMessage("Вставь VLESS-ссылку. Она сохранится только в приватном хранилище этого телефона и не попадёт в GitHub.")
            .setView(input)
            .setPositiveButton("СОХРАНИТЬ И ПОДКЛЮЧИТЬ", (dialog, which) -> {
                String value = input.getText().toString().trim();
                if (!value.toLowerCase().startsWith("vless://")) {
                    setStatus("Нужна корректная ссылка vless://");
                    return;
                }
                prefs.edit().putString(VLESS_PREF, value).apply();
                prepareServerPoolAndConnect();
            })
            .setNegativeButton("Отмена", null).show();
    }

    private void requestVpnPermissionForConfig(String config) {
        try {
            Intent prepare = VpnService.prepare(this);
            pendingVlessUri = config;
            if (prepare != null) startActivityForResult(prepare, VPN_REQUEST);
            else startVpnService(config);
        } catch (Exception e) { setStatus("Ошибка запуска VPN: " + e.getMessage()); }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == VPN_REQUEST) {
            if (resultCode == RESULT_OK && pendingVlessUri != null) startVpnService(pendingVlessUri);
            else setStatus("Разрешение Android на VPN не выдано.");
            pendingVlessUri = null;
        }
    }

    private void startVpnService(String config) {
        prefs.edit().putString("singbox_config", config).apply();
        Intent intent = new Intent(this, GuriVpnService.class)
            .setAction(GuriVpnService.ACTION_CONNECT)
            .putExtra(GuriVpnService.EXTRA_CONFIG, config);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent);
        else startService(intent);
        setStatus("Запускаем sing-box и подключаемся к стартовому VLESS-серверу…");
    }

    private String buildSingBoxConfig(List<String> rawLinks) throws Exception {
        JSONArray tags = new JSONArray();
        JSONArray outbounds = new JSONArray();
        int index = 0;
        for (String raw : rawLinks) {
            try {
                JSONObject node = buildVlessOutbound(raw, index);
                if (node != null) {
                    tags.put(node.getString("tag"));
                    outbounds.put(node);
                    index++;
                }
            } catch (Exception e) {
                android.util.Log.w("GuriVPN", "Skip unsupported VLESS node: " + e.getMessage());
            }
            if (index >= MAX_VLESS_NODES) break;
        }
        if (index == 0) throw new IllegalArgumentException("В пуле нет поддерживаемых VLESS-серверов");
        // Probe Telegram itself: a route is useful for GURI only if Telegram is reachable.
        // urltest automatically switches between all configured VLESS outbounds on failures.
        outbounds.put(new JSONObject().put("type", "urltest").put("tag", "auto")
            .put("outbounds", tags).put("url", "https://telegram.org/")
            .put("interval", "15s").put("tolerance", 100).put("interrupt_exist_connections", true));
        outbounds.put(new JSONObject().put("type", "direct").put("tag", "direct"));
        JSONObject tun = new JSONObject().put("type", "tun").put("tag", "tun-in")
            .put("address", new JSONArray().put("172.19.0.1/30").put("fdfe:dcba:9876::1/126"))
            .put("auto_route", true).put("mtu", 1500);
        // DNS must not use the urltest group that itself needs DNS for Telegram probes.
        // Resolve names through the physical network to avoid a DNS -> auto -> urltest loop.
        JSONObject dns = new JSONObject().put("servers", new JSONArray().put(
            new JSONObject().put("type", "udp").put("tag", "remote-dns")
                .put("server", "1.1.1.1").put("server_port", 53).put("detour", "direct")
        )).put("final", "remote-dns");
        JSONObject route = new JSONObject()
            .put("rules", new JSONArray().put(new JSONObject().put("port", 53).put("action", "hijack-dns")))
            .put("auto_detect_interface", true).put("final", "auto");
        return new JSONObject().put("log", new JSONObject().put("level", "info"))
            .put("dns", dns).put("inbounds", new JSONArray().put(tun))
            .put("outbounds", outbounds).put("route", route).toString();
    }

    private JSONObject buildVlessOutbound(String raw, int index) throws Exception {
        Uri uri = Uri.parse(raw.trim());
        if (!"vless".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getPort() <= 0) return null;
        String uuid = uri.getUserInfo();
        if (uuid == null || uuid.isEmpty()) return null;
        String transport = uri.getQueryParameter("type");
        if (transport == null || transport.isEmpty()) transport = "tcp";
        transport = transport.toLowerCase(java.util.Locale.ROOT);
        JSONObject outbound = new JSONObject().put("type", "vless").put("tag", "vless-" + index)
            .put("server", uri.getHost()).put("server_port", uri.getPort()).put("uuid", uuid);
        String flow = uri.getQueryParameter("flow");
        if (flow != null && !flow.isEmpty()) outbound.put("flow", flow);
        if ("grpc".equals(transport)) {
            String service = uri.getQueryParameter("serviceName");
            if (service == null) service = uri.getQueryParameter("service_name");
            JSONObject grpc = new JSONObject().put("type", "grpc");
            if (service != null && !service.isEmpty()) grpc.put("service_name", service);
            outbound.put("transport", grpc);
        } else if ("ws".equals(transport)) {
            JSONObject ws = new JSONObject().put("type", "ws");
            String path = uri.getQueryParameter("path");
            if (path != null && !path.isEmpty()) ws.put("path", path);
            String host = uri.getQueryParameter("host");
            if (host != null && !host.isEmpty()) ws.put("headers", new JSONObject().put("Host", host));
            outbound.put("transport", ws);
        } else if ("httpupgrade".equals(transport) || "http-upgrade".equals(transport)) {
            JSONObject up = new JSONObject().put("type", "httpupgrade");
            String path = uri.getQueryParameter("path");
            if (path != null && !path.isEmpty()) up.put("path", path);
            String host = uri.getQueryParameter("host");
            if (host != null && !host.isEmpty()) up.put("host", host);
            outbound.put("transport", up);
        } else if (!"tcp".equals(transport) && !"raw".equals(transport)) return null;

        String security = uri.getQueryParameter("security");
        if (security == null) security = "none";
        if ("reality".equalsIgnoreCase(security) || "tls".equalsIgnoreCase(security)) {
            JSONObject tls = new JSONObject().put("enabled", true);
            String sni = uri.getQueryParameter("sni");
            if (sni != null && !sni.isEmpty()) tls.put("server_name", sni);
            String fp = uri.getQueryParameter("fp");
            if ("reality".equalsIgnoreCase(security)) {
                // sing-box Reality requires uTLS; public feeds frequently omit fp.
                // Chrome is the interoperable default when the link has no fingerprint.
                if (fp == null || fp.isEmpty()) fp = "chrome";
                tls.put("utls", new JSONObject().put("enabled", true).put("fingerprint", fp));
                String pbk = uri.getQueryParameter("pbk");
                if (pbk == null || pbk.isEmpty()) pbk = uri.getQueryParameter("publicKey");
                if (pbk == null || pbk.isEmpty()) return null;
                JSONObject reality = new JSONObject().put("enabled", true).put("public_key", pbk);
                String sid = uri.getQueryParameter("sid");
                if (sid == null || sid.isEmpty()) sid = uri.getQueryParameter("shortId");
                if (sid != null && !sid.isEmpty()) reality.put("short_id", sid);
                tls.put("reality", reality);
            } else {
                String insecure = uri.getQueryParameter("allowInsecure");
                if ("1".equals(insecure) || "true".equalsIgnoreCase(insecure)) tls.put("insecure", true);
            }
            outbound.put("tls", tls);
        } else if (!"none".equalsIgnoreCase(security)) return null;
        return outbound;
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
            prefs.edit().putString(VLESS_PREF, value).apply();
            setStatus("Стартовая VLESS-конфигурация импортирована в локальное хранилище. Нажми «Подключить встроенный VPN».");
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
