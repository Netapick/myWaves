package com.mywaves.app.widget;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import org.json.JSONArray;

/** Dessine le widget dans un bitmap. Toutes les cotes sont en dp. */
final class TideRenderer {
    private static final int SUN = 0xFFFFCC33;
    private final int GROUND, WATER, BOX, ACCENT, SOFT, INK;

    /** Hauteur d'eau sur le seuil sous laquelle le panneau passe en alerte : le réglage de l'app, comme la notification. */
    private final double sillWarning;
    /** Même correction de la mesure brute que dans l'app (domain/sillLevel.ts). */
    private static final double OBSERVED_CORRECTION_M = -0.1;
    /** Hauteur du seuil en m, ou NaN si ce port n'a pas de seuil. */
    private final double sill;

    /** true après draw() si le panneau d'alerte est affiché : le widget doit clignoter. */
    boolean alarm;
    /** Image « éteinte » du clignotement. */
    boolean blinkOff;

    TideRenderer(boolean night, double sill, double sillWarning) {
        this.sillWarning = sillWarning;
        this.sill = sill;
        GROUND = night ? 0xFF041F26 : 0xFF063B45;
        WATER = night ? 0xFF0B3A43 : 0xFF0D5C69;
        BOX = night ? 0xFF1C525C : 0xFF1A6E7B;
        ACCENT = night ? 0xFF6FE3CF : 0xFF7DF0DC;
        SOFT = night ? 0xFFAACBCE : 0xFFB9DDE0;
        INK = night ? 0xFFF1F6F6 : 0xFFFFFFFF;
    }
    private static final TimeZone ZONE = TimeZone.getTimeZone("Europe/Paris");
    private static final String[] COMPASS = {"N", "NE", "E", "SE", "S", "SO", "O", "NO"};

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Canvas c;

    Bitmap draw(int w, int h, float scale, String name, TideData d, String message, long now) {
        Bitmap bmp = Bitmap.createBitmap(Math.round(w * scale), Math.round(h * scale), Bitmap.Config.ARGB_8888);
        c = new Canvas(bmp);
        c.scale(scale, scale);
        Path clip = new Path();
        clip.addRoundRect(new RectF(0, 0, w, h), 26, 26, Path.Direction.CW);
        c.clipPath(clip);
        c.drawColor(GROUND);

        boolean wide = w >= 250, tall = h >= 280;
        float edge = w < 150 ? 14 : 20, top = h < 140 ? 10 : 16;
        float titleRoom = w - edge - 52 - 22;
        String title = fit(name, 15, titleRoom, true);
        text(title, edge, top + 18, 15, ACCENT, true, Paint.Align.LEFT);
        float caret = edge + p.measureText(title) + 2;
        Path chevron = new Path();
        chevron.moveTo(caret + 7.5f, top + 6.75f);
        chevron.lineTo(caret + 13.75f, top + 13);
        chevron.lineTo(caret + 7.5f, top + 19.25f);
        stroke(chevron, ACCENT, 1.6f);

        refreshIcon(w - 32, 32);

        if (d == null || d.tide.isEmpty()) {
            text(fit(message, 15, w - 2 * edge, false), edge, h / 2f + 8, 15, INK, false, Paint.Align.LEFT);
            return bmp;
        }

        boolean metres = d.hasDatum;
        TideData.Extreme next = d.next(now);
        String wave = "–", meta = "de vagues";
        JSONArray cur = null;
        for (int i = 0; i < d.waves.length(); i++) {
            JSONArray row = d.waves.optJSONArray(i);
            if (row != null && row.optLong(0) <= now) cur = row;
        }
        if (cur != null) {
            wave = num(cur.optDouble(1), 1) + " m";
            if (cur.optDouble(2) > 0) meta += " · " + Math.round(cur.optDouble(2)) + " s";
            if (wide && w >= 330 && cur.optDouble(3) >= 0) meta += " · " + COMPASS[(int) Math.round(cur.optDouble(3) / 45) % 8];
        }
        if (now - d.fetchedAt > 3 * TideData.HOUR) meta = "données de " + clock(d.fetchedAt);

        float hero = h < 140 ? 28 : 34;
        boolean roomy = wide && h >= 190;
        float y = top + (roomy ? 33 : 20) + hero;
        float leftRoom = wide ? w * 0.5f - edge : w - 2 * edge;
        text(fit(wave, hero, leftRoom, true), edge, y, hero, INK, true, Paint.Align.LEFT);
        if (!wide && !tall && w >= 175) {
            Path waves = new Path();
            for (int k = 0; k < 3; k++) {
                float b = 7 + 4 * k;
                waves.moveTo(2.6f, b);
                waves.cubicTo(4.6f, b - 2.4f, 7f, b - 2.4f, 10f, b - 0.6f);
                waves.cubicTo(13f, b + 1.2f, 15.4f, b + 1.2f, 17.4f, b - 1.2f);
            }
            c.save();
            c.translate(w - 16 - 34, y - 16);
            c.scale(1.7f, 1.7f);
            stroke(waves, ACCENT, 1.41f);
            c.restore();
        }
        boolean showMeta = h >= 180;
        if (showMeta) {
            y += roomy ? 26 : 22;
            text(fit(meta, 14, wide ? w * 0.52f - edge : w - 2 * edge, false), edge, y, 14, SOFT, false, Paint.Align.LEFT);
        }

        String sillText = null;
        boolean danger = false;
        if (!Double.isNaN(sill) && metres && !d.approx) {
            boolean fresh = !Double.isNaN(d.gaugeValue) && now - d.gaugeTime < 45 * 60_000L;
            double water = (fresh ? d.gaugeValue + OBSERVED_CORRECTION_M : d.levelAt(now)) - sill;
            // Le widget n'est redessiné que toutes les 30 min : on alerte aussi sur la demi-heure à venir.
            double soon = water + d.levelAt(now + 30 * 60_000L) - d.levelAt(now);
            danger = Math.min(water, soon) < sillWarning;
            sillText = "Seuil " + (fresh ? "" : "≈ ") + (water < 0 ? "−" : "+") + num(Math.abs(water), 1) + " m";
        }
        if (sillText != null) {
            if (wide) sillBadge(sillText, danger, w - 56, top - 1, w - 56 - caret - 22);
            else if (h >= 200) sillBadge(sillText, danger, -edge, h - (tall ? 34 : 56), w - 2 * edge);
        }

        int coef = d.coefficient(now);
        String coefText = coef > 0 ? "Coef ≈ " + coef : null;
        if (wide) {
            float x = w - edge, ry = top + 20 + 26;
            if (next != null) {
                text(next.high ? "Pleine mer" : "Basse mer", x, ry, 15, ACCENT, true, Paint.Align.RIGHT);
                String when = clock(next.t) + (metres && w >= 300 ? " · " + (d.approx ? "≈ " : "") + num(next.v, 1) + " m" : "");
                text(when, x, ry + (roomy ? 23 : 21), 15, INK, false, Paint.Align.RIGHT);
            }
            if (coefText != null && h >= 180) text(coefText, x, ry + (roomy ? 47 : 42), 15, SOFT, false, Paint.Align.RIGHT);
        } else if (coefText != null && h >= 200 && (sillText == null || tall)) {
            y += 19;
            text(coefText, edge, y, 13, SOFT, false, Paint.Align.LEFT);
        }

        Calendar cal = Calendar.getInstance(ZONE, Locale.FRANCE);
        cal.setTimeInMillis(now);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long start = cal.getTimeInMillis();
        cal.add(Calendar.DAY_OF_MONTH, 1);
        long end = cal.getTimeInMillis();

        float seaTop = y + 6;
        float footer = tall ? 0 : (wide ? (h >= 190 ? 26 : 0) : 30);
        float seaH = tall ? Math.min(130, h * 0.28f) : h - seaTop - footer;
        boolean tag = seaH >= 47;
        float t0 = seaTop + (tag ? 27 : 10), t1 = Math.max(t0 + 8, seaTop + seaH * (tag ? 0.8f : 0.72f));

        int n = 96;
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        double[] v = new double[n + 1];
        for (int i = 0; i <= n; i++) {
            v[i] = d.levelAt(start + (end - start) * i / n);
            lo = Math.min(lo, v[i]);
            hi = Math.max(hi, v[i]);
        }
        lo -= 0.1;
        hi += 0.1;
        double span = hi - lo;
        Path line = new Path(), water = new Path();
        for (int i = 0; i <= n; i++) {
            float px = 13 + (w - 26) * i / (float) n, py = (float) (t0 + (1 - (v[i] - lo) / span) * (t1 - t0));
            if (i == 0) line.moveTo(0, py);
            line.lineTo(px, py);
            if (i == n) line.lineTo(w, py);
        }
        water.addPath(line);
        water.lineTo(w, h);
        water.lineTo(0, h);
        water.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(WATER);
        c.drawPath(water, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2.5f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(ACCENT);
        c.drawPath(line, p);
        p.setStyle(Paint.Style.FILL);

        float nx = 13 + (w - 26) * (now - start) / (float) (end - start);
        float ny = (float) (t0 + (1 - (d.levelAt(now) - lo) / span) * (t1 - t0));
        p.setColor(GROUND);
        c.drawCircle(nx, ny, 9, p);
        p.setColor(SUN);
        c.drawCircle(nx, ny, 6, p);

        String level = null;
        if (!Double.isNaN(d.gaugeValue) && now - d.gaugeTime < 45 * 60_000L) level = num(d.gaugeValue, 2) + " m";
        else if (metres) level = "≈ " + num(d.levelAt(now), 2) + " m";
        if (level != null && seaH >= 55) {
            style(13, INK, true, Paint.Align.CENTER);
            float tw = p.measureText(level) + 12;
            float cx = Math.max(tw / 2 + 6, Math.min(w - tw / 2 - 6, nx));
            float bottom = ny - 8;
            p.setColor(BOX);
            c.drawRoundRect(new RectF(cx - tw / 2, bottom - 17, cx + tw / 2, bottom), 8.5f, 8.5f, p);
            text(level, cx, bottom - 4f, 13, INK, true, Paint.Align.CENTER);
        }

        if (!wide && !tall) {
            if (next != null) {
                text(fit((next.high ? "Haute " : "Basse ") + clock(next.t), 13, w - 2 * edge, true),
                        edge, h - 14, 13, INK, true, Paint.Align.LEFT);
            }
            return bmp;
        }
        float axisY = tall ? seaTop + seaH + 14 : h - 20;
        if (tall || h >= 190) {
            int[] hours = w < 230 ? new int[]{6, 18} : new int[]{6, 12, 18};
            for (int hour : hours) text((hour < 10 ? "0" : "") + hour + " h", 13 + (w - 26) * hour / 24f, axisY, 12, SOFT, false, Paint.Align.CENTER);
        }
        if (tall) {
            List<TideData.Extreme> rows = new ArrayList<>();
            for (TideData.Extreme e : d.tide) if (e.t >= start && e.t < end + TideData.DAY / 2) rows.add(e);
            float room = h - axisY - 26 - (!wide && sillText != null ? 30 : 0);
            int fits = Math.max(1, Math.min(rows.size(), (int) (room / 34)));
            float pitch = room / fits;
            float ry = axisY + 10 + pitch / 2 + 5;
            int from = Math.min(Math.max(0, rows.indexOf(next) - fits + 1), Math.max(0, rows.size() - fits));
            for (int i = from; i < rows.size() && i < from + fits; i++) {
                TideData.Extreme e = rows.get(i);
                boolean on = e == next;
                int color = on ? ACCENT : (e.t <= now ? SOFT : INK);
                String kind = e.high ? "Haute" : "Basse";
                if (wide) {
                    text(kind, edge, ry, 15, color, on, Paint.Align.LEFT);
                    text(clock(e.t), edge + 50, ry, 15, color, on, Paint.Align.LEFT);
                    if (metres) text((d.approx ? "≈ " : "") + num(e.v, 1) + " m", w - edge, ry, 15, color, on, Paint.Align.RIGHT);
                } else {
                    text(fit(kind + " " + clock(e.t), 13, w - 2 * edge, on), edge, ry, 13, color, on, Paint.Align.LEFT);
                }
                ry += pitch;
            }
        }
        return bmp;
    }

    /** Pastille du seuil ; x > 0 = bord droit, x < 0 = bord gauche à -x. */
    private void sillBadge(String label, boolean danger, float x, float y, float room) {
        float icon = danger ? 20 : 0;
        style(13, INK, true, Paint.Align.LEFT);
        float bw = p.measureText(label) + 18 + icon;
        if (bw > room) return;
        alarm = danger;
        int red = blinkOff ? 0xFF6E1B18 : 0xFFD92D20;
        float left = x > 0 ? x - bw : -x;
        p.setColor(danger ? red : BOX);
        c.drawRoundRect(new RectF(left, y, left + bw, y + 26), 13, 13, p);
        if (danger) {
            float ix = left + 8, iy = y + 5;
            Path sign = new Path();
            sign.moveTo(ix + 8, iy);
            sign.lineTo(ix + 16.5f, iy + 15);
            sign.lineTo(ix - 0.5f, iy + 15);
            sign.close();
            p.setColor(0xFFFFFFFF);
            c.drawPath(sign, p);
            text("!", ix + 8, iy + 13.5f, 12, red, true, Paint.Align.CENTER);
        }
        text(label, left + 9 + icon, y + 17.5f, 13, 0xFFFFFFFF, true, Paint.Align.LEFT);
    }

    private void stroke(Path path, int color, float width) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(width);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(color);
        c.drawPath(path, p);
        p.setStyle(Paint.Style.FILL);
    }

    private void refreshIcon(float cx, float cy) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(BOX);
        c.drawCircle(cx, cy, 16, p);
        // Même flèche que le widget Claude (arrowClockwise), tracée sur une grille de 256.
        Path a = new Path();
        a.addArc(new RectF(40, 40, 216, 216), 45, 270);
        a.lineTo(224, 98);
        a.moveTo(176, 98);
        a.lineTo(224, 98);
        a.lineTo(224, 50);
        c.save();
        c.translate(cx - 10, cy - 10);
        c.scale(20 / 256f, 20 / 256f);
        stroke(a, INK, 25);
        c.restore();
    }

    private void style(float size, int color, boolean bold, Paint.Align align) {
        p.setStyle(Paint.Style.FILL);
        p.setTextSize(size);
        p.setColor(color);
        p.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        p.setTextAlign(align);
        p.setFontFeatureSettings("tnum");
    }

    private void text(String s, float x, float y, float size, int color, boolean bold, Paint.Align align) {
        style(size, color, bold, align);
        c.drawText(s, x, y, p);
    }

    private String fit(String s, float size, float room, boolean bold) {
        style(size, INK, bold, Paint.Align.LEFT);
        if (p.measureText(s) <= room) return s;
        String t = s;
        while (t.length() > 1 && p.measureText(t + "…") > room) t = t.substring(0, t.length() - 1);
        return t.trim() + "…";
    }

    private static String num(double v, int decimals) {
        return String.format(Locale.FRANCE, "%." + decimals + "f", v);
    }

    private static String clock(long t) {
        SimpleDateFormat f = new SimpleDateFormat("HH:mm", Locale.FRANCE);
        f.setTimeZone(ZONE);
        return f.format(new Date(t));
    }
}
