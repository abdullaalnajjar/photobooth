package com.maknoon.print;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;

public final class MainActivity extends Activity {
    private static final int GREEN = 0xFF2E7D32, RED = 0xFFC62828, GOLD = 0xFF9C7A3C;
    private TextView printerLine, statusLine, log;
    private EditText ipField;
    private final String[] formatKeys = {"auto", "jpeg", "pwg", "urf"};

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        PrintService.start(this);
        setContentView(buildUi());
        Logbook.watch(text -> log.setText(text.isEmpty() ? "لا يوجد نشاط بعد" : text));
        refreshPrinterLine();
        if (!Settings.load(this).configured()) findPrinters();
        else checkStatus();
    }

    @Override
    protected void onDestroy() {
        Logbook.watch(null);
        super.onDestroy();
    }

    // ------------------------------------------------------------------ UI

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView title = text("مكنون للطباعة", 26, GOLD);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        root.addView(text("يستقبل الصور من البوث ويرسلها إلى طابعة SELPHY مباشرة، بدون نافذة طباعة وبأعلى جودة. اترك هذا التطبيق مثبّتاً، وسيعمل في الخلفية.", 15, Color.DKGRAY));

        root.addView(header("الطابعة"));
        printerLine = text("", 16, Color.BLACK);
        root.addView(printerLine);
        statusLine = text("", 15, Color.DKGRAY);
        root.addView(statusLine);
        LinearLayout row = hrow();
        row.addView(button("ابحث عن الطابعة", v -> findPrinters()), weight());
        row.addView(button("فحص الحالة", v -> checkStatus()), weight());
        root.addView(row);

        root.addView(text("أو اكتب عنوان IP الطابعة يدوياً (من إعدادات Wi-Fi في الطابعة):", 14, Color.DKGRAY));
        LinearLayout ipRow = hrow();
        ipField = new EditText(this);
        ipField.setHint("192.168.1.50");
        ipField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        ipField.setText(Settings.load(this).host);
        ipField.setTextDirection(View.TEXT_DIRECTION_LTR);
        ipRow.addView(ipField, weight());
        ipRow.addView(button("حفظ", v -> {
            String ip = ipField.getText().toString().trim();
            if (ip.isEmpty()) return;
            Settings.savePrinter(this, "SELPHY", ip, 631, "ipp/print");
            refreshPrinterLine();
            checkStatus();
        }));
        root.addView(ipRow);

        root.addView(header("الطباعة"));
        CheckBox fill = new CheckBox(this);
        fill.setText("املأ الورقة بالكامل (يُقص جزء صغير من الأطراف)");
        fill.setChecked(Settings.load(this).fill);
        fill.setOnCheckedChangeListener((b, on) -> Settings.prefs(this).edit().putBoolean("fill", on).apply());
        root.addView(fill);
        CheckBox borderless = new CheckBox(this);
        borderless.setText("بدون هوامش بيضاء");
        borderless.setChecked(Settings.load(this).borderless);
        borderless.setOnCheckedChangeListener((b, on) -> Settings.prefs(this).edit().putBoolean("borderless", on).apply());
        root.addView(borderless);

        root.addView(text("صيغة الإرسال (اتركها تلقائي إلا إذا خرجت الصورة بشكل غير صحيح):", 14, Color.DKGRAY));
        Spinner format = new Spinner(this);
        format.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"تلقائي (موصى به)", "JPEG", "PWG Raster", "Apple Raster (URF)"}));
        String cur = Settings.load(this).format;
        for (int i = 0; i < formatKeys.length; i++) if (formatKeys[i].equals(cur)) format.setSelection(i);
        format.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                Settings.prefs(MainActivity.this).edit().putString("format", formatKeys[pos]).apply();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) {}
        });
        root.addView(format);
        root.addView(button("طباعة صفحة تجريبية", v -> testPrint()));

        root.addView(header("تشغيل دائم"));
        root.addView(text("حتى لا يوقف أندرويد الخدمة أثناء المناسبة، اسمح للتطبيق بالعمل بدون توفير البطارية.", 14, Color.DKGRAY));
        LinearLayout svc = hrow();
        svc.addView(button("استثناء من توفير البطارية", v -> askBattery()), weight());
        svc.addView(button("إيقاف الخدمة", v -> { PrintService.stop(this); toast("تم الإيقاف. افتح التطبيق لتشغيلها من جديد."); }), weight());
        root.addView(svc);

        root.addView(header("النشاط"));
        log = text("", 13, Color.DKGRAY);
        log.setTextDirection(View.TEXT_DIRECTION_ANY_RTL);
        root.addView(log);
        root.addView(text("الإصدار " + PrintHub.VERSION, 12, Color.GRAY));
        return scroll;
    }

    private void refreshPrinterLine() {
        PrinterClient.Config c = Settings.load(this);
        if (!c.configured()) { printerLine.setText("لم يتم اختيار طابعة بعد"); printerLine.setTextColor(RED); return; }
        String name = Settings.printerName(this);
        printerLine.setText((name.isEmpty() ? "طابعة" : name) + "  —  " + c.host);
        printerLine.setTextColor(Color.BLACK);
        ipField.setText(c.host);
    }

    // ------------------------------------------------------------------ actions

    private void findPrinters() {
        statusLine.setText("جاري البحث عن الطابعات على شبكة Wi-Fi…");
        statusLine.setTextColor(Color.DKGRAY);
        new PrinterFinder(this).find(7000, list -> {
            if (isFinishing()) return;
            if (list.isEmpty()) {
                statusLine.setText("لم أجد طابعة. تأكد أن الطابعة مشغّلة ومتصلة بنفس شبكة Wi-Fi، أو اكتب عنوانها يدوياً.");
                statusLine.setTextColor(RED);
                return;
            }
            if (list.size() == 1) { choose(list.get(0)); return; }
            String[] names = new String[list.size()];
            for (int i = 0; i < names.length; i++) names[i] = list.get(i).name + "  (" + list.get(i).host + ")";
            new AlertDialog.Builder(this).setTitle("اختر الطابعة")
                    .setItems(names, (d, which) -> choose(list.get(which))).show();
        });
    }

    private void choose(PrinterFinder.Found f) {
        Settings.savePrinter(this, f.name, f.host, f.port, f.path);
        Logbook.add("تم اختيار الطابعة: " + f.name + " (" + f.host + ")");
        refreshPrinterLine();
        checkStatus();
    }

    private void checkStatus() {
        statusLine.setText("جاري الفحص…");
        statusLine.setTextColor(Color.DKGRAY);
        final PrinterClient.Config c = Settings.load(this);
        new Thread(() -> {
            PrinterClient.Status s = new PrinterClient(c, null).status();
            runOnUiThread(() -> {
                if (s.error != null) { statusLine.setText(s.error); statusLine.setTextColor(RED); return; }
                StringBuilder b = new StringBuilder(s.problem == null ? "✓ الطابعة جاهزة" : "✗ " + s.problem);
                if (!s.model.isEmpty()) b.append("\n").append(s.model);
                if (!s.media.isEmpty()) b.append("\nالورق: ").append(s.media);
                if (!s.markers.isEmpty()) b.append("\nالحبر: ").append(s.markers);
                statusLine.setText(b.toString());
                statusLine.setTextColor(s.problem == null ? GREEN : RED);
            });
        }).start();
    }

    private void testPrint() {
        PrintHub hub = PrintService.hub();
        if (hub == null) { PrintService.start(this); toast("جاري تشغيل الخدمة، حاول بعد ثانيتين"); return; }
        toast("جاري إرسال صفحة تجريبية…");
        final byte[] photo = testPhoto();
        new Thread(() -> {
            PrinterClient.Result r = hub.printNow(photo);
            runOnUiThread(() -> toast(r.message));
        }).start();
    }

    private byte[] testPhoto() {
        int w = 1200, h = 1800;
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, w, h, 0xFFF6EBD9, 0xFFD9B98A, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);
        int[] colors = {Color.RED, 0xFFFF9800, Color.YELLOW, 0xFF4CAF50, 0xFF2196F3, 0xFF3F51B5, 0xFF9C27B0, Color.BLACK};
        for (int i = 0; i < colors.length; i++) { p.setColor(colors[i]); c.drawRect(i * w / 8f, 1250, (i + 1) * w / 8f, 1450, p); }
        for (int i = 0; i < 16; i++) { int g = i * 17; p.setColor(Color.rgb(g, g, g)); c.drawRect(i * w / 16f, 1450, (i + 1) * w / 16f, 1550, p); }
        p.setColor(GOLD);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextSize(150);
        c.drawText("مكنون", w / 2f, 600, p);
        p.setTypeface(Typeface.DEFAULT);
        p.setTextSize(64);
        p.setColor(0xFF5D4632);
        c.drawText("صفحة تجريبية للطباعة", w / 2f, 760, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(10);
        c.drawRect(30, 30, w - 30, h - 30, p);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 95, out);
        b.recycle();
        return out.toByteArray();
    }

    private void askBattery() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (Build.VERSION.SDK_INT >= 23 && pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } else {
                toast("التطبيق مستثنى بالفعل ✓");
            }
        } catch (Exception e) {
            startActivity(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    // ------------------------------------------------------------------ helpers

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setPadding(0, dp(4), 0, dp(4));
        t.setGravity(Gravity.START);
        return t;
    }

    private TextView header(String s) {
        TextView t = text(s, 18, GOLD);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(18), 0, dp(4));
        return t;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout hrow() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }

    private static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
