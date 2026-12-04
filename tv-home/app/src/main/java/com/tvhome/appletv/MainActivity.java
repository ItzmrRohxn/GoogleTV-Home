package com.tvhome.appletv;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/**
 * Apple TV style home screen: black background, greeting + clock + date top left,
 * Wi-Fi and Settings pills top right, a dock band with four favourite apps, and the
 * rest of the apps in a grid that scrolls up when you press Down.
 *
 * Everything is built in code (no layout XML) and uses only framework classes, so the
 * only build dependency is the Android SDK itself. Minimum Android 5.1 (SDK 22).
 */
public class MainActivity extends Activity {

    private static final int DEFAULT_GLOW = 0xFF7A0A14;
    private static final float FOCUS_SCALE = 1.06f;

    private float density;
    private int sw, sh;
    private int margin, gap, bandPad, tileW, tileH, headerH, scrollH, cols;

    private GlowView glow;
    private TextView nameLabel, greeting, wifiPill, settingsPill;
    private TextClock ampmClock;
    private ScrollView scroll;
    private LinearLayout content;
    private Cell wifiCell, settingsCell;

    private final List<List<Cell>> rows = new ArrayList<>();
    private final List<View> rowViews = new ArrayList<>();
    private int selRow = -1, selCol = 0, pillMem = 1, dockMem = 0;

    private boolean dirty = true, loading = false;
    private ValueAnimator glowAnim;
    private int glowColor = DEFAULT_GLOW;
    private BroadcastReceiver pkgReceiver;

    // ------------------------------------------------------------------ model

    static class AppEntry {
        String label;
        String pkg;
        Intent intent;
        Drawable image;
        boolean banner;
        int glow;
    }

    static class Cell {
        View view;
        View border;
        TextView label;
        Intent intent;
        String title = "";
        int glow;
        boolean pill;
    }

    // -------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        DisplayMetrics m = getResources().getDisplayMetrics();
        density = m.density;
        sw = m.widthPixels;
        sh = m.heightPixels;

        cols = Math.max(1, getResources().getInteger(R.integer.dock_columns));
        margin = (int) (sw * 0.065f);
        gap = (int) (sw * 0.025f);
        bandPad = dp(10);
        tileW = (sw - 2 * margin - 2 * bandPad - (cols - 1) * gap) / cols;
        tileH = tileW * 9 / 16;
        headerH = (int) (sh * 0.30f);
        scrollH = sh - headerH;

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        glow = new GlowView(this);
        root.addView(glow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        buildHeader(root);

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(dp(40));
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setFocusable(false);
        scroll.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        scroll.setClipToPadding(false);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, scrollH);
        sp.topMargin = headerH;
        root.addView(scroll, sp);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(margin, 0, margin, 0);
        content.setClipChildren(false);
        content.setClipToPadding(false);
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);

        pkgReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                dirty = true;
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_REPLACED);
        f.addDataScheme("package");
        registerReceiver(pkgReceiver, f);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateGreeting();
        updateWifi();
        if (dirty) {
            loadApps();
        }
    }

    @Override
    protected void onDestroy() {
        if (pkgReceiver != null) {
            try {
                unregisterReceiver(pkgReceiver);
            } catch (Throwable ignored) {
            }
        }
        if (glowAnim != null) {
            glowAnim.cancel();
        }
        super.onDestroy();
    }

    // ----------------------------------------------------------------- header

    private void buildHeader(FrameLayout root) {
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        greeting = new TextView(this);
        greeting.setTextColor(0xCCFFFFFF);
        greeting.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        greeting.setLetterSpacing(0.12f);
        greeting.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        left.addView(greeting);

        LinearLayout timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setGravity(Gravity.BOTTOM);
        timeRow.setBaselineAligned(false);

        TextClock time = new TextClock(this);
        time.setFormat12Hour("h:mm");
        time.setFormat24Hour("H:mm");
        time.setTextColor(Color.WHITE);
        time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 44);
        time.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
        time.setIncludeFontPadding(false);
        timeRow.addView(time);

        ampmClock = new TextClock(this);
        ampmClock.setFormat12Hour("a");
        ampmClock.setFormat24Hour("a");
        ampmClock.setTextColor(Color.WHITE);
        ampmClock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        ampmClock.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        ampmClock.setPadding(dp(4), 0, 0, dp(7));
        ampmClock.setVisibility(DateFormat.is24HourFormat(this) ? View.GONE : View.VISIBLE);
        timeRow.addView(ampmClock);

        View divider = new View(this);
        divider.setBackgroundColor(0x55FFFFFF);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(1), dp(22));
        dlp.leftMargin = dp(14);
        dlp.rightMargin = dp(14);
        dlp.bottomMargin = dp(6);
        timeRow.addView(divider, dlp);

        TextClock date = new TextClock(this);
        date.setFormat12Hour("EEEE d MMMM");
        date.setFormat24Hour("EEEE d MMMM");
        date.setAllCaps(true);
        date.setLetterSpacing(0.1f);
        date.setTextColor(0xCCFFFFFF);
        date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        date.setPadding(0, 0, 0, dp(7));
        timeRow.addView(date);

        left.addView(timeRow);

        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        llp.leftMargin = margin;
        llp.topMargin = (int) (sh * 0.05f);
        root.addView(left, llp);

        LinearLayout pills = new LinearLayout(this);
        pills.setOrientation(LinearLayout.HORIZONTAL);

        wifiPill = makePill("Wi-Fi");
        settingsPill = makePill("Settings");

        wifiCell = new Cell();
        wifiCell.view = wifiPill;
        wifiCell.pill = true;
        wifiCell.intent = new Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        settingsCell = new Cell();
        settingsCell.view = settingsPill;
        settingsCell.pill = true;
        settingsCell.intent = new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        pills.addView(wifiPill);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = dp(12);
        pills.addView(settingsPill, slp);

        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        plp.rightMargin = margin;
        plp.topMargin = (int) (sh * 0.085f);
        root.addView(pills, plp);
    }

    private TextView makePill(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setPadding(dp(18), dp(8), dp(18), dp(8));
        t.setBackground(pillBg(false));
        return t;
    }

    private GradientDrawable pillBg(boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(on ? 0x40FFFFFF : 0x26FFFFFF);
        g.setCornerRadius(dp(30));
        g.setStroke(dp(on ? 2 : 1), on ? 0xFFFFFFFF : 0x33FFFFFF);
        return g;
    }

    private void updateGreeting() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String s = h < 12 ? "GOOD MORNING" : (h < 17 ? "GOOD AFTERNOON" : "GOOD EVENING");
        greeting.setText(s);
        ampmClock.setVisibility(DateFormat.is24HourFormat(this) ? View.GONE : View.VISIBLE);
    }

    private void updateWifi() {
        String text = "Wi-Fi";
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            WifiInfo wi = wm == null ? null : wm.getConnectionInfo();
            if (wi != null && wi.getNetworkId() != -1) {
                String s = wi.getSSID();
                if (s != null && !s.toLowerCase(Locale.ROOT).contains("unknown")) {
                    if (s.length() > 1 && s.startsWith("\"") && s.endsWith("\"")) {
                        s = s.substring(1, s.length() - 1);
                    }
                    if (!s.isEmpty()) {
                        text = s;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        wifiPill.setText(text);
    }

    // ------------------------------------------------------------ app loading

    private void loadApps() {
        if (loading) {
            return;
        }
        loading = true;
        dirty = false;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<AppEntry> apps = queryApps();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        loading = false;
                        if (isFinishing()) {
                            return;
                        }
                        build(apps);
                        if (dirty) {
                            loadApps();
                        }
                    }
                });
            }
        }).start();
    }

    private List<AppEntry> queryApps() {
        PackageManager pm = getPackageManager();
        LinkedHashMap<String, AppEntry> map = new LinkedHashMap<>();
        String[] cats = {Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER};
        for (String cat : cats) {
            Intent q = new Intent(Intent.ACTION_MAIN);
            q.addCategory(cat);
            List<ResolveInfo> list = pm.queryIntentActivities(q, 0);
            for (ResolveInfo ri : list) {
                if (ri.activityInfo == null) {
                    continue;
                }
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(getPackageName()) || map.containsKey(pkg)) {
                    continue;
                }
                AppEntry e = new AppEntry();
                e.pkg = pkg;
                CharSequence l = ri.loadLabel(pm);
                e.label = l == null ? pkg : l.toString();

                Drawable d = null;
                try {
                    d = ri.activityInfo.loadBanner(pm);
                } catch (Throwable ignored) {
                }
                e.banner = d != null;
                if (d == null) {
                    try {
                        d = ri.loadIcon(pm);
                    } catch (Throwable ignored) {
                    }
                }
                e.image = d;
                e.glow = sampleColor(d);

                Intent li = new Intent(Intent.ACTION_MAIN);
                li.addCategory(cat);
                li.setClassName(pkg, ri.activityInfo.name);
                li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                e.intent = li;
                map.put(pkg, e);
            }
        }
        List<AppEntry> out = new ArrayList<>(map.values());
        Collections.sort(out, new Comparator<AppEntry>() {
            @Override
            public int compare(AppEntry a, AppEntry b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });
        return out;
    }

    /** Average colour of the saturated, bright pixels of an image; 0 if there are none. */
    private int sampleColor(Drawable d) {
        if (d == null) {
            return 0;
        }
        try {
            Bitmap b = Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            Rect old = d.copyBounds();
            d.setBounds(0, 0, 16, 9);
            d.draw(c);
            d.setBounds(old);

            double r = 0, g = 0, bl = 0, w = 0;
            float[] hsv = new float[3];
            for (int y = 0; y < 9; y++) {
                for (int x = 0; x < 16; x++) {
                    int p = b.getPixel(x, y);
                    if (Color.alpha(p) < 200) {
                        continue;
                    }
                    Color.colorToHSV(p, hsv);
                    double weight = hsv[1] * hsv[2];
                    if (weight < 0.15) {
                        continue;
                    }
                    r += Color.red(p) * weight;
                    g += Color.green(p) * weight;
                    bl += Color.blue(p) * weight;
                    w += weight;
                }
            }
            b.recycle();
            if (w == 0) {
                return 0;
            }
            return Color.rgb((int) (r / w), (int) (g / w), (int) (bl / w));
        } catch (Throwable t) {
            return 0;
        }
    }

    // ------------------------------------------------------------------ build

    private AppEntry findApp(List<AppEntry> list, String want) {
        String w = want.trim().toLowerCase(Locale.ROOT);
        if (w.isEmpty()) {
            return null;
        }
        for (AppEntry e : list) {
            if (e.label.toLowerCase(Locale.ROOT).equals(w)) {
                return e;
            }
        }
        for (AppEntry e : list) {
            if (e.label.toLowerCase(Locale.ROOT).startsWith(w)) {
                return e;
            }
        }
        for (AppEntry e : list) {
            if (e.label.toLowerCase(Locale.ROOT).contains(w)) {
                return e;
            }
        }
        return null;
    }

    private void build(List<AppEntry> apps) {
        content.removeAllViews();
        rows.clear();
        rowViews.clear();
        selRow = -1;

        String[] want = getResources().getStringArray(R.array.dock_apps);
        List<AppEntry> rest = new ArrayList<>(apps);
        List<AppEntry> dock = new ArrayList<>();
        for (String w : want) {
            if (dock.size() >= cols) {
                break;
            }
            AppEntry f = findApp(rest, w);
            if (f != null) {
                dock.add(f);
                rest.remove(f);
            }
        }
        while (dock.size() < cols && !rest.isEmpty()) {
            dock.add(rest.remove(0));
        }

        int labelH = dp(52);
        int labelGap = dp(8);
        int rowGap = (int) (sh * 0.05f);
        int peek = (int) (sh * 0.075f);
        int bandH = tileH + 2 * bandPad;
        int spacer = Math.max(0, scrollH - peek - rowGap - bandH - labelGap - labelH);

        content.addView(new View(this), new LinearLayout.LayoutParams(1, spacer));

        nameLabel = new TextView(this);
        nameLabel.setTextColor(Color.WHITE);
        nameLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32);
        nameLabel.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        nameLabel.setSingleLine(true);
        nameLabel.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        nameLabel.setPadding(bandPad, 0, 0, 0);
        content.addView(nameLabel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, labelH));

        LinearLayout band = new LinearLayout(this);
        band.setOrientation(LinearLayout.HORIZONTAL);
        band.setPadding(bandPad, bandPad, bandPad, bandPad);
        band.setClipChildren(false);
        band.setClipToPadding(false);
        GradientDrawable bb = new GradientDrawable();
        bb.setColor(0x26FFFFFF);
        bb.setCornerRadius(dp(26));
        bb.setStroke(dp(1), 0x33FFFFFF);
        band.setBackground(bb);
        LinearLayout.LayoutParams bandLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bandLp.topMargin = labelGap;
        content.addView(band, bandLp);

        List<Cell> dockCells = new ArrayList<>();
        for (int i = 0; i < dock.size(); i++) {
            Cell c = makeCell(dock.get(i));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(tileW, tileH);
            if (i < dock.size() - 1) {
                lp.rightMargin = gap;
            }
            band.addView(c.view, lp);
            dockCells.add(c);
        }

        List<Cell> pillRow = new ArrayList<>();
        pillRow.add(wifiCell);
        pillRow.add(settingsCell);

        rows.add(pillRow);
        rowViews.add(null);
        rows.add(dockCells);
        rowViews.add(band);

        for (int i = 0; i < rest.size(); i += cols) {
            LinearLayout rowL = new LinearLayout(this);
            rowL.setOrientation(LinearLayout.HORIZONTAL);
            rowL.setPadding(bandPad, 0, 0, 0);
            rowL.setClipChildren(false);
            rowL.setClipToPadding(false);

            List<Cell> rc = new ArrayList<>();
            int end = Math.min(rest.size(), i + cols);
            for (int j = i; j < end; j++) {
                Cell c = makeCell(rest.get(j));

                LinearLayout box = new LinearLayout(this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setClipChildren(false);
                box.addView(c.view, new LinearLayout.LayoutParams(tileW, tileH));

                TextView lab = new TextView(this);
                lab.setText(rest.get(j).label);
                lab.setTextColor(0x99FFFFFF);
                lab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                lab.setSingleLine(true);
                lab.setEllipsize(android.text.TextUtils.TruncateAt.END);
                lab.setGravity(Gravity.CENTER);
                lab.setPadding(0, dp(8), 0, 0);
                c.label = lab;
                box.addView(lab, new LinearLayout.LayoutParams(tileW, dp(30)));

                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (j < end - 1) {
                    blp.rightMargin = gap;
                }
                rowL.addView(box, blp);
                rc.add(c);
            }

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = rowGap;
            content.addView(rowL, rlp);
            rows.add(rc);
            rowViews.add(rowL);
        }

        content.addView(new View(this), new LinearLayout.LayoutParams(1, scrollH / 2));

        scroll.scrollTo(0, 0);
        if (!dockCells.isEmpty()) {
            select(1, Math.min(dockMem, dockCells.size() - 1));
        } else {
            nameLabel.setText("");
            select(0, Math.min(pillMem, 1));
        }
    }

    private Cell makeCell(AppEntry e) {
        final int radius = dp(14);

        FrameLayout tile = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF26262A);
        bg.setCornerRadius(radius);
        tile.setBackground(bg);
        tile.setClipToOutline(true);
        tile.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });

        ImageView img = new ImageView(this);
        if (e.image != null) {
            img.setImageDrawable(e.image);
        }
        if (e.banner) {
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        } else {
            img.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            int p = tileH / 5;
            img.setPadding(p, p, p, p);
        }
        tile.addView(img, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View border = new View(this);
        GradientDrawable bd = new GradientDrawable();
        bd.setColor(Color.TRANSPARENT);
        bd.setStroke(dp(3), Color.WHITE);
        bd.setCornerRadius(radius);
        border.setBackground(bd);
        border.setVisibility(View.INVISIBLE);
        tile.addView(border, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        Cell c = new Cell();
        c.view = tile;
        c.border = border;
        c.intent = e.intent;
        c.title = e.label;
        c.glow = e.glow;
        return c;
    }

    // ------------------------------------------------------------- navigation

    private Cell cellAt(int r, int c) {
        if (r < 0 || r >= rows.size()) {
            return null;
        }
        List<Cell> row = rows.get(r);
        if (c < 0 || c >= row.size()) {
            return null;
        }
        return row.get(c);
    }

    private void applyFocus(Cell c, boolean on) {
        float s = on ? FOCUS_SCALE : 1f;
        c.view.animate().scaleX(s).scaleY(s).setDuration(140).start();
        if (c.pill) {
            c.view.setBackground(pillBg(on));
        } else if (c.border != null) {
            c.border.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
        }
        if (c.label != null) {
            c.label.setTextColor(on ? 0xFFFFFFFF : 0x99FFFFFF);
        }
    }

    private void select(int row, int col) {
        Cell old = cellAt(selRow, selCol);
        if (old != null) {
            applyFocus(old, false);
        }
        Cell c = cellAt(row, col);
        if (c == null) {
            return;
        }
        selRow = row;
        selCol = col;
        if (row == 0) {
            pillMem = col;
        }
        if (row == 1) {
            dockMem = col;
            nameLabel.setText(c.title);
            setGlow(c.glow != 0 ? c.glow : DEFAULT_GLOW);
        }
        applyFocus(c, true);
        ensureVisible(row);
    }

    private void ensureVisible(int row) {
        if (row == 1) {
            scroll.smoothScrollTo(0, 0);
        } else if (row >= 2 && row < rowViews.size()) {
            View rv = rowViews.get(row);
            if (rv != null) {
                scroll.smoothScrollTo(0, Math.max(0, rv.getTop() - (int) (scrollH * 0.12f)));
            }
        }
    }

    private void move(int dr, int dc) {
        if (rows.isEmpty() || selRow < 0) {
            return;
        }
        int r = selRow;
        int c = selCol;
        if (dr != 0) {
            int nr = r + dr;
            if (nr < 0 || nr >= rows.size() || rows.get(nr).isEmpty()) {
                return;
            }
            int nc;
            if (nr == 0) {
                nc = pillMem;
            } else if (nr == 1 && r == 0) {
                nc = dockMem;
            } else {
                nc = c;
            }
            nc = Math.min(nc, rows.get(nr).size() - 1);
            select(nr, nc);
        } else {
            int nc = c + dc;
            if (nc < 0 || nc >= rows.get(r).size()) {
                return;
            }
            select(r, nc);
        }
    }

    private void activate() {
        Cell c = cellAt(selRow, selCol);
        if (c == null || c.intent == null) {
            return;
        }
        try {
            startActivity(c.intent);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean mine = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT
                || k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN
                || k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER
                || k == KeyEvent.KEYCODE_NUMPAD_ENTER || k == KeyEvent.KEYCODE_BUTTON_A
                || k == KeyEvent.KEYCODE_BACK;
        if (!mine) {
            return super.dispatchKeyEvent(e);
        }
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            switch (k) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    move(0, -1);
                    break;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    move(0, 1);
                    break;
                case KeyEvent.KEYCODE_DPAD_UP:
                    move(-1, 0);
                    break;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    move(1, 0);
                    break;
                case KeyEvent.KEYCODE_BACK:
                    break;
                default:
                    if (e.getRepeatCount() == 0) {
                        activate();
                    }
                    break;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ glow

    private void setGlow(int color) {
        if (color == glowColor) {
            return;
        }
        if (glowAnim != null) {
            glowAnim.cancel();
        }
        glowAnim = ValueAnimator.ofObject(new ArgbEvaluator(), glowColor, color);
        glowAnim.setDuration(450);
        glowAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                glowColor = (Integer) a.getAnimatedValue();
                glow.setGlowColor(glowColor);
            }
        });
        glowAnim.start();
    }

    private int dp(float v) {
        return (int) (v * density + 0.5f);
    }

    /** Soft radial glow behind the screen, drawn with a plain gradient (no blur). */
    static class GlowView extends View {
        private int color = DEFAULT_GLOW;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        GlowView(Context ctx) {
            super(ctx);
        }

        void setGlowColor(int c) {
            color = c;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            int rr = Color.red(color);
            int gg = Color.green(color);
            int bb = Color.blue(color);
            RadialGradient grad = new RadialGradient(
                    w * 0.32f, h * 0.37f, w * 0.75f,
                    new int[]{Color.argb(150, rr, gg, bb), Color.argb(60, rr, gg, bb), Color.argb(0, rr, gg, bb)},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
            paint.setShader(grad);
            canvas.drawRect(0, 0, w, h, paint);
        }
    }
}
