package com.guri.vpnmanager;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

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
    private static final String PREFS = "happ_finder";
    private static final String SAVED_LINKS = "saved_links";
    private static final int BG = Color.rgb(13, 17, 26);
    private static final int PANEL = Color.rgb(25, 32, 45);
    private static final int ACCENT = Color.rgb(91, 156, 255);
    private static final Pattern LINK_PATTERN = Pattern.compile(
            "(?i)(happ://[^\\s\\\"'<>]+|(?:vless|vmess|trojan|ss|socks)://[^\\s\\\"'<>]+|https?://[^\\s\\\"'<>]+)");

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private EditText linkInput;
    private TextView status;
    private LinearLayout savedContainer;
    private SharedPreferences preferences;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        preferences = getSharedPreferences(PREFS, MODE_PRIVATE);
        buildScreen();
        handleIncomingIntent(getIntent());
        renderSavedLinks();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    private void buildScreen() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(28), dp(20), dp(28));
        root.setBackgroundColor(BG);
        scroll.addView(root);

        TextView brand = new TextView(this);
        brand.setText("HAPP FINDER");
        brand.setTextColor(Color.WHITE);
        brand.setTextSize(27);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        brand.setLetterSpacing(0.08f);
        root.addView(brand);

        TextView subtitle = new TextView(this);
        subtitle.setText("Поиск, хранение и импорт VPN-подписок");
        subtitle.setTextColor(Color.LTGRAY);
        subtitle.setTextSize(14);
        subtitle.setPadding(0, dp(5), 0, dp(22));
        root.addView(subtitle);

        TextView searchTitle = sectionTitle("Поиск публичных источников");
        root.addView(searchTitle);
        TextView searchInfo = body("Ищем открытые публикации Telegram и веб-страницы с VPN-ссылками. Результаты открываются во внешнем поиске; найденную ссылку можно отправить в HAPP Finder через меню «Поделиться».");
        root.addView(searchInfo);

        Button searchButton = primaryButton("Искать подписки в Telegram");
        searchButton.setOnClickListener(v -> openPublicSearch());
        root.addView(searchButton, spaced());

        View divider = new View(this);
        divider.setBackgroundColor(Color.rgb(48, 58, 75));
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(-1, dp(1));
        dividerParams.setMargins(0, dp(22), 0, dp(20));
        root.addView(divider, dividerParams);

        root.addView(sectionTitle("Добавить подписку"));
        linkInput = new EditText(this);
        linkInput.setSingleLine(false);
        linkInput.setMinLines(2);
        linkInput.setTextSize(14);
        linkInput.setHint("Вставь ссылку HAPP / VLESS / VMess / HTTPS…");
        linkInput.setHintTextColor(Color.GRAY);
        linkInput.setTextColor(Color.WHITE);
        linkInput.setPadding(dp(14), dp(12), dp(14), dp(12));
        linkInput.setBackgroundColor(PANEL);
        root.addView(linkInput, spaced());

        Button saveButton = primaryButton("Сохранить подписку");
        saveButton.setOnClickListener(v -> saveFromInput());
        root.addView(saveButton, spaced());

        Button importButton = secondaryButton("Выбрать VPN-приложение и импортировать");
        importButton.setOnClickListener(v -> importFromInput());
        root.addView(importButton, spaced());

        status = body("Готово. Можно вставить ссылку или поделиться ею с приложением из Telegram.");
        status.setPadding(0, dp(12), 0, dp(8));
        root.addView(status);

        View divider2 = new View(this);
        divider2.setBackgroundColor(Color.rgb(48, 58, 75));
        LinearLayout.LayoutParams divider2Params = new LinearLayout.LayoutParams(-1, dp(1));
        divider2Params.setMargins(0, dp(20), 0, dp(20));
        root.addView(divider2, divider2Params);

        TextView savedTitle = sectionTitle("Мои подписки");
        root.addView(savedTitle);
        savedContainer = new LinearLayout(this);
        savedContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(savedContainer);

        TextView footer = body("Импорт выполняется через стандартное меню Android. Совместимость зависит от выбранного VPN-клиента. Подключение VPN всегда подтверждается в самом клиенте.");
        footer.setTextSize(12);
        footer.setPadding(0, dp(24), 0, 0);
        root.addView(footer);

        setContentView(scroll);
    }

    private void openPublicSearch() {
        String query = "site:t.me/s (happ://add OR vless:// OR vmess:// OR trojan:// OR ss://) VPN subscription";
        try {
            Uri uri = Uri.parse("https://www.google.com/search?q=" + URLEncoder.encode(query, "UTF-8"));
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
            setStatus("Открыт поиск публичных Telegram-публикаций. Ссылку из результата отправь через «Поделиться» → HAPP Finder.");
        } catch (Exception e) {
            setStatus("Не удалось открыть поиск: " + e.getMessage());
        }
    }

    private void saveFromInput() {
        String link = extractLink(linkInput.getText().toString());
        if (link == null) {
            setStatus("Не найдена поддерживаемая ссылка. Проверь формат.");
            return;
        }
        saveLink(link);
        linkInput.setText(link);
        setStatus("Подписка сохранена на устройстве.");
        renderSavedLinks();
        if (isHttp(link)) checkHttpLink(link);
    }

    private void importFromInput() {
        String link = extractLink(linkInput.getText().toString());
        if (link == null) {
            setStatus("Сначала вставь ссылку подписки.");
            return;
        }
        saveLink(link);
        renderSavedLinks();
        launchVpnChooser(link);
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        String incoming = null;
        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            incoming = intent.getStringExtra(Intent.EXTRA_TEXT);
        } else if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
            incoming = intent.getData().toString();
        }
        String link = extractLink(incoming);
        if (link != null && linkInput != null) {
            linkInput.setText(link);
            saveLink(link);
            setStatus("Получена ссылка из другого приложения. Можно сохранить или передать VPN-клиенту.");
            renderSavedLinks();
        }
    }

    private String extractLink(String text) {
        if (text == null) return null;
        Matcher matcher = LINK_PATTERN.matcher(text.trim());
        if (!matcher.find()) return null;
        String link = matcher.group(1).replaceAll("[),.;]+$", "");
        String lower = link.toLowerCase();
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("happ://") || lower.startsWith("vless://")
                || lower.startsWith("vmess://") || lower.startsWith("trojan://")
                || lower.startsWith("ss://") || lower.startsWith("socks://")) {
            return link;
        }
        return null;
    }

    private void saveLink(String link) {
        Set<String> links = new LinkedHashSet<>(preferences.getStringSet(SAVED_LINKS, Collections.emptySet()));
        links.add(link);
        preferences.edit().putStringSet(SAVED_LINKS, links).apply();
    }

    private void removeLink(String link) {
        Set<String> links = new LinkedHashSet<>(preferences.getStringSet(SAVED_LINKS, Collections.emptySet()));
        links.remove(link);
        preferences.edit().putStringSet(SAVED_LINKS, links).apply();
        renderSavedLinks();
    }

    private void renderSavedLinks() {
        if (savedContainer == null) return;
        savedContainer.removeAllViews();
        List<String> links = new ArrayList<>(preferences.getStringSet(SAVED_LINKS, Collections.emptySet()));
        Collections.sort(links);
        if (links.isEmpty()) {
            savedContainer.addView(body("Пока нет сохранённых подписок."));
            return;
        }
        for (String link : links) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(13), dp(12), dp(13), dp(12));
            card.setBackgroundColor(PANEL);
            LinearLayout.LayoutParams cardParams = spaced();
            savedContainer.addView(card, cardParams);

            TextView value = body(shorten(link, 110));
            value.setTextColor(Color.WHITE);
            card.addView(value);

            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            Button send = smallButton("Импорт");
            send.setOnClickListener(v -> launchVpnChooser(link));
            Button remove = smallButton("Удалить");
            remove.setOnClickListener(v -> removeLink(link));
            actions.addView(send, new LinearLayout.LayoutParams(0, dp(44), 1));
            actions.addView(remove, new LinearLayout.LayoutParams(0, dp(44), 1));
            card.addView(actions);
        }
    }

    private void launchVpnChooser(String link) {
        try {
            Intent intent;
            if (link.toLowerCase().startsWith("happ://")) {
                intent = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
            } else {
                intent = new Intent(Intent.ACTION_SEND);
                intent.setType("text/plain");
                intent.putExtra(Intent.EXTRA_TEXT, link);
            }
            startActivity(Intent.createChooser(intent, "Выбрать VPN-приложение"));
            setStatus("Выбери VPN-клиент. Если его нет в списке, попробуй открыть ссылку напрямую из установленного клиента.");
        } catch (Exception e) {
            setStatus("Не удалось передать ссылку: " + e.getMessage());
        }
    }

    private void checkHttpLink(String link) {
        executor.execute(() -> {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(link).openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(8000);
                connection.setReadTimeout(8000);
                connection.setInstanceFollowRedirects(true);
                connection.setRequestProperty("User-Agent", "HAPP-Finder/2.0");
                int code = connection.getResponseCode();
                runOnUiThread(() -> setStatus("HTTP-проверка ссылки: ответ сервера " + code + ". Это проверка доступности, а не гарантия работоспособности VPN."));
            } catch (Exception e) {
                runOnUiThread(() -> setStatus("Не удалось проверить ссылку: " + e.getMessage()));
            } finally {
                if (connection != null) connection.disconnect();
            }
        });
    }

    private boolean isHttp(String link) {
        return link.startsWith("http://") || link.startsWith("https://");
    }

    private String shorten(String value, int max) {
        if (value.length() <= max) return value;
        return value.substring(0, max - 1) + "…";
    }

    private void setStatus(String message) {
        if (status != null) status.setText(message);
    }

    private TextView sectionTitle(String value) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(Color.WHITE);
        view.setTextSize(18);
        view.setPadding(0, dp(5), 0, dp(8));
        return view;
    }

    private TextView body(String value) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(Color.LTGRAY);
        view.setTextSize(13);
        view.setLineSpacing(dp(2), 1f);
        return view;
    }

    private Button primaryButton(String value) {
        Button button = new Button(this);
        button.setText(value);
        button.setTextColor(Color.WHITE);
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        return button;
    }

    private Button secondaryButton(String value) {
        Button button = new Button(this);
        button.setText(value);
        button.setTextColor(Color.WHITE);
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(54, 68, 91)));
        return button;
    }

    private Button smallButton(String value) {
        Button button = new Button(this);
        button.setText(value);
        button.setTextSize(12);
        button.setTextColor(Color.WHITE);
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(54, 68, 91)));
        return button;
    }

    private LinearLayout.LayoutParams spaced() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(7), 0, dp(7));
        return params;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
