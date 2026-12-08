package com.guri.craneremote;

import android.app.Activity;
import android.os.Bundle;
import android.hardware.ConsumerIrManager;
import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public class MainActivity extends Activity {
    private ConsumerIrManager ir;
    private TextView status;
    private final int[] testPattern = {9000, 4500, 560, 560, 560, 560};

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ir = (ConsumerIrManager) getSystemService(Context.CONSUMER_IR_SERVICE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(24, 28, 24, 24);
        root.setBackgroundColor(Color.rgb(18, 20, 26));

        TextView title = new TextView(this);
        title.setText("GURI · IR TEST"); title.setTextColor(Color.WHITE); title.setTextSize(25); title.setGravity(Gravity.CENTER);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));
        TextView warning = new TextView(this);
        warning.setText("Только тест ИК-передатчика\nНе управляет кран-балкой. F21-E1B использует радиоканал.");
        warning.setTextColor(Color.rgb(255, 190, 90)); warning.setTextSize(15); warning.setGravity(Gravity.CENTER); warning.setPadding(0, 20, 0, 20);
        root.addView(warning, new LinearLayout.LayoutParams(-1, -2));
        status = new TextView(this); status.setTextColor(Color.LTGRAY); status.setTextSize(16); status.setGravity(Gravity.CENTER); status.setText(hasIr() ? "ИК-передатчик обнаружен" : "ИК-передатчик не обнаружен");
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));

        String[] labels = {"Вверх · тест", "Вниз · тест", "Влево · тест", "Вправо · тест", "Пуск · тест", "STOP · тест"};
        for (String label : labels) {
            Button b = new Button(this); b.setText(label); b.setTextSize(16);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.setMargins(0, 8, 0, 0); root.addView(b, lp);
            b.setOnClickListener(v -> sendTest());
        }
        setContentView(root);
    }

    private boolean hasIr() { return ir != null && ir.hasIrEmitter(); }
    private void sendTest() {
        if (!hasIr()) { status.setText("ИК-передатчик не найден"); return; }
        try { ir.transmit(38000, testPattern); status.setText("Отправлен общий тестовый ИК-сигнал (38 кГц)"); }
        catch (Exception e) { status.setText("Ошибка отправки ИК-сигнала: " + e.getMessage()); }
    }
}
