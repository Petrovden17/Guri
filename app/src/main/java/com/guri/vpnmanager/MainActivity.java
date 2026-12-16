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
    private static final long START_POST = 7099L;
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
        root.addView(text("Автоматический поиск VPN-подписок · версия 6.0.0", 15, Color.LTGRAY, false));
        root.addView(text("Проверяет канал @PROXY_ZAWR, начиная с публикации №7099, и последующие сообщения. Ничего вводить вручную не нужно.", 13, Color.LTGRAY, false), spaced());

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

    private void startScan() {
        if (!vpnConnected) {
            setStatus("Сначала подключи встроенный VPN. Поиск Telegram без туннеля не запускается.");
            connectBuiltInVpn();
            return;
        }
        scanButton.setEnabled(false);
        setStatus("Подключаемся к Telegram-каналу @PROXY_ZAWR и ищем публикацию №7099 и новые сообщения…");
        worker.execute(() -> {
            LinkedHashSet<String> batch = new LinkedHashSet<>();
            int pages = 0;
            long oldestSeen = Long.MAX_VALUE;
            boolean reachedStartPost = false;
            String scanProblem = null;
            try {
                String page = get("https://t.me/s/" + CHANNEL, 15000);
                while (page != null && !page.isEmpty() && pages < 45 && !Thread.currentThread().isInterrupted()) {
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
                    publishStatus("Канал @" + CHANNEL + ": проверено страниц " + pages + ", найдено ссылок " + batch.size() + "…");
                    if (oldestOnPage <= START_POST) {
                        reachedStartPost = true;
                        break;
                    }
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
            final boolean reached = reachedStartPost;
            final long oldest = oldestSeen;
            final int pagesChecked = pages;
            final String problemForUi = scanProblem;
            runOnUiThread(() -> {
                scanButton.setEnabled(true);
                renderResults();
                if (batch.isEmpty() && problemForUi != null) {
                    setStatus(problemForUi + " Проверено страниц: " + pagesChecked + ".");
                } else if (batch.isEmpty()) {
                    setStatus("В просмотренных публикациях @" + CHANNEL + " ссылки подписок не обнаружены. Проверено страниц: " + pagesChecked
                        + (oldest == Long.MAX_VALUE ? "." : ", самая старая публикация: " + oldest + ".")
                        + (reached ? " Публикация №" + START_POST + " достигнута." : " До публикации №" + START_POST + " ещё не дошли."));
                } else {
                    setStatus("Готово: найдено новых ссылок " + batch.size() + ", всего сохранено " + found.size()
                        + ". " + (reached ? "Дошли до публикации №" + START_POST + "." : "Проверена доступная часть канала."));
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
                setStatus("Встроенный VPN подключён. Начинаю поиск в Telegram через туннель…");
                startScan();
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
        String vless = prefs.getString(VLESS_PREF, "");
        if (vless.isEmpty()) {
            showVlessImportDialog();
        } else {
            requestVpnPermission(vless);
        }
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
                requestVpnPermission(value);
            })
            .setNegativeButton("Отмена", null).show();
    }

    private void requestVpnPermission(String vless) {
        try {
            String config = buildSingBoxConfig(vless);
            Intent prepare = VpnService.prepare(this);
            pendingVlessUri = config;
            if (prepare != null) startActivityForResult(prepare, VPN_REQUEST);
            else startVpnService(config);
        } catch (Exception e) {
            setStatus("Ошибка конфигурации VLESS: " + e.getMessage());
        }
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

    private String buildSingBoxConfig(String raw) throws Exception {
        Uri uri = Uri.parse(raw.trim());
        if (!"vless".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getPort() <= 0)
            throw new IllegalArgumentException("Неверная VLESS-ссылка");
        String uuid = uri.getUserInfo();
        if (uuid == null || uuid.isEmpty()) throw new IllegalArgumentException("В ссылке отсутствует UUID");
        String transport = uri.getQueryParameter("type");
        String security = uri.getQueryParameter("security");
        if (transport == null) transport = "tcp";
        if (!"grpc".equalsIgnoreCase(transport))
            throw new IllegalArgumentException("Пока поддерживается стартовый транспорт gRPC");
        String serviceName = uri.getQueryParameter("serviceName");
        if (serviceName == null) serviceName = "";
        JSONObject outbound = new JSONObject()
            .put("type", "vless").put("tag", "proxy")
            .put("server", uri.getHost()).put("server_port", uri.getPort())
            .put("uuid", uuid)
            .put("transport", new JSONObject().put("type", "grpc").put("service_name", serviceName))
            .put("tls", new JSONObject().put("enabled", security != null && !security.equalsIgnoreCase("none")));
        String sni = uri.getQueryParameter("sni");
        if (sni != null && !sni.isEmpty() && outbound.getJSONObject("tls").optBoolean("enabled"))
            outbound.getJSONObject("tls").put("server_name", sni);
        JSONArray outbounds = new JSONArray().put(outbound).put(new JSONObject().put("type", "direct").put("tag", "direct"));
        JSONObject tun = new JSONObject().put("type", "tun").put("tag", "tun-in")
            .put("address", new JSONArray().put("172.19.0.1/30").put("fdfe:dcba:9876::1/126"))
            .put("auto_route", true).put("mtu", 1500);
        JSONObject dns = new JSONObject().put("servers", new JSONArray().put(
            new JSONObject().put("type", "udp").put("tag", "remote-dns")
                .put("server", "1.1.1.1").put("server_port", 53).put("detour", "proxy")
        )).put("final", "remote-dns");
        JSONObject route = new JSONObject()
            .put("rules", new JSONArray().put(new JSONObject().put("port", 53).put("action", "hijack-dns")))
            .put("auto_detect_interface", true).put("final", "proxy");
        return new JSONObject().put("log", new JSONObject().put("level", "info"))
            .put("dns", dns).put("inbounds", new JSONArray().put(tun))
            .put("outbounds", outbounds).put("route", route).toString();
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
