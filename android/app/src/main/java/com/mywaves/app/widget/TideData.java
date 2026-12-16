package com.mywaves.app.widget;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Données d'un spot pour le widget : marées, vagues, mesure SHOM, coefficient estimé. */
final class TideData {
    static final long HOUR = 3_600_000L;
    static final long DAY = 86_400_000L;
    /** Même référence que src/domain/tideCoefficient.ts. */
    private static final double BREST_REFERENCE_RANGE_M = 6.1;

    static final class Extreme {
        final long t;
        final double v;
        final boolean high;

        Extreme(long t, double v, boolean high) {
            this.t = t;
            this.v = v;
            this.high = high;
        }
    }

    long fetchedAt;
    /** Extrêmes en mètres ; au-dessus du zéro hydrographique si {@link #hasDatum}. */
    List<Extreme> tide = new ArrayList<>();
    List<Extreme> brest = new ArrayList<>();
    boolean hasDatum;
    long gaugeTime;
    double gaugeValue = Double.NaN;
    /** Lignes [instant ms, hauteur m, période s, direction °]. */
    JSONArray waves = new JSONArray();

    Extreme next(long now) {
        for (Extreme e : tide) if (e.t > now) return e;
        return null;
    }

    double levelAt(long t) {
        if (tide.isEmpty()) return 0;
        if (t <= tide.get(0).t) return tide.get(0).v;
        for (int i = 0; i < tide.size() - 1; i++) {
            Extreme a = tide.get(i), b = tide.get(i + 1);
            if (t < b.t) {
                return a.v + (b.v - a.v) * (1 - Math.cos(Math.PI * (t - a.t) / (double) (b.t - a.t))) / 2;
            }
        }
        return tide.get(tide.size() - 1).v;
    }

    /** Coefficient estimé sur le marnage à Brest, ou -1. */
    int coefficient(long now) {
        for (int i = 1; i < brest.size(); i++) {
            if (brest.get(i).t > now) {
                double range = Math.abs(brest.get(i).v - brest.get(i - 1).v);
                return (int) Math.round(Math.max(20, Math.min(120, range / BREST_REFERENCE_RANGE_M * 100)));
            }
        }
        return -1;
    }

    static TideData fetch(double lat, double lon, int stationId, long now) throws IOException, JSONException {
        String url = String.format(Locale.US,
                "https://marine-api.open-meteo.com/v1/marine?latitude=%.4f,48.3809&longitude=%.4f,-4.4954"
                        + "&hourly=sea_level_height_msl,wave_height,wave_period,wave_direction"
                        + "&timeformat=unixtime&timezone=GMT&past_days=2&forecast_days=3&cell_selection=sea",
                lat, lon);
        JSONArray both = new JSONArray(get(url));
        JSONObject spot = both.getJSONObject(0).getJSONObject("hourly");
        JSONObject ref = both.getJSONObject(1).getJSONObject("hourly");
        JSONArray time = spot.getJSONArray("time");
        JSONArray level = spot.getJSONArray("sea_level_height_msl");

        TideData d = new TideData();
        d.fetchedAt = now;
        double datum = 0;
        if (stationId > 0) {
            try {
                datum = d.readGauge(stationId, time, level, now);
            } catch (IOException | JSONException | ParseException e) {
                datum = 0; // marégraphe indisponible : on garde la courbe du modèle
            }
        }
        d.tide = extremes(time, level, datum);
        if (d.tide.size() < 2) throw new IOException("Pas de marée pour ce spot");
        d.brest = extremes(ref.getJSONArray("time"), ref.getJSONArray("sea_level_height_msl"), 0);
        JSONArray h = spot.optJSONArray("wave_height"), p = spot.optJSONArray("wave_period"),
                dir = spot.optJSONArray("wave_direction");
        for (int i = 0; h != null && i < time.length(); i++) {
            if (h.isNull(i)) continue;
            JSONArray row = new JSONArray();
            row.put(time.getLong(i) * 1000).put(h.getDouble(i));
            row.put(p == null || p.isNull(i) ? -1 : p.getDouble(i));
            row.put(dir == null || dir.isNull(i) ? -1 : dir.getDouble(i));
            d.waves.put(row);
        }
        return d;
    }

    /** Lit le marégraphe et renvoie le décalage modèle → zéro hydrographique. */
    private double readGauge(int stationId, JSONArray time, JSONArray level, long now)
            throws IOException, JSONException, ParseException {
        SimpleDateFormat day = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        day.setTimeZone(TimeZone.getTimeZone("UTC"));
        String url = "https://services.data.shom.fr/maregraphie/observation/json/" + stationId
                + "?sources=1&dtStart=" + day.format(new Date(now - 13 * HOUR)) + "&dtEnd=" + day.format(new Date(now + DAY));
        JSONArray obs = new JSONObject(get(url)).getJSONArray("data");
        SimpleDateFormat stamp = new SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.US);
        stamp.setTimeZone(TimeZone.getTimeZone("UTC"));
        double sum = 0;
        int n = 0;
        long first = Long.MAX_VALUE, last = 0;
        for (int k = 0; k < obs.length(); k++) {
            JSONObject o = obs.getJSONObject(k);
            if (o.isNull("value")) continue;
            long t = stamp.parse(o.getString("timestamp").replace('-', '/')).getTime();
            double v = o.getDouble("value");
            if (t > now + 600_000) continue;
            if (t > gaugeTime) {
                gaugeTime = t;
                gaugeValue = v;
            }
            if (t < now - (long) (12.42 * HOUR)) continue;
            for (int i = 1; i < time.length(); i++) {
                long b = time.getLong(i) * 1000;
                if (b > t) {
                    if (level.isNull(i - 1) || level.isNull(i)) break;
                    long a = time.getLong(i - 1) * 1000;
                    double m = level.getDouble(i - 1) + (level.getDouble(i) - level.getDouble(i - 1)) * (t - a) / (double) (b - a);
                    sum += v - m;
                    n++;
                    first = Math.min(first, t);
                    last = Math.max(last, t);
                    break;
                }
            }
        }
        if (n > 30 && last - first > 11 * HOUR) {
            hasDatum = true;
            return sum / n;
        }
        return 0;
    }

    static List<Extreme> extremes(JSONArray time, JSONArray level, double datum) throws JSONException {
        List<Extreme> out = new ArrayList<>();
        for (int i = 1; i < time.length() - 1; i++) {
            if (level.isNull(i - 1) || level.isNull(i) || level.isNull(i + 1)) continue;
            double a = level.getDouble(i - 1), b = level.getDouble(i), c = level.getDouble(i + 1);
            boolean high = b > a && b >= c, low = b < a && b <= c;
            if (!high && !low) continue;
            double den = a - 2 * b + c, x = den != 0 ? (a - c) / (2 * den) : 0;
            out.add(new Extreme(Math.round((time.getLong(i) + x * 3600) * 1000), b - (a - c) * x / 4 + datum, high));
        }
        return out;
    }

    private static String get(String address) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(4000);
        c.setReadTimeout(4000);
        c.setRequestProperty("User-Agent", "myWaves-widget");
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            StringBuilder s = new StringBuilder();
            try (InputStream in = c.getInputStream();
                 BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                char[] buf = new char[8192];
                int k;
                while ((k = r.read(buf)) > 0) s.append(buf, 0, k);
            }
            return s.toString();
        } finally {
            c.disconnect();
        }
    }

    String toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("at", fetchedAt).put("datum", hasDatum).put("waves", waves);
        o.put("tide", pack(tide)).put("brest", pack(brest));
        if (!Double.isNaN(gaugeValue)) o.put("gt", gaugeTime).put("gv", gaugeValue);
        return o.toString();
    }

    static TideData fromJson(String json) throws JSONException {
        JSONObject o = new JSONObject(json);
        TideData d = new TideData();
        d.fetchedAt = o.getLong("at");
        d.hasDatum = o.getBoolean("datum");
        d.waves = o.getJSONArray("waves");
        d.tide = unpack(o.getJSONArray("tide"));
        d.brest = unpack(o.getJSONArray("brest"));
        if (o.has("gv")) {
            d.gaugeTime = o.getLong("gt");
            d.gaugeValue = o.getDouble("gv");
        }
        return d;
    }

    private static JSONArray pack(List<Extreme> list) throws JSONException {
        JSONArray a = new JSONArray();
        for (Extreme e : list) a.put(new JSONArray().put(e.t).put(e.v).put(e.high));
        return a;
    }

    private static List<Extreme> unpack(JSONArray a) throws JSONException {
        List<Extreme> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONArray e = a.getJSONArray(i);
            out.add(new Extreme(e.getLong(0), e.getDouble(1), e.getBoolean(2)));
        }
        return out;
    }
}
