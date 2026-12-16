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
    /** Mètres de marnage à Saint-Malo pour un point de coefficient. */
    private static final double SAINT_MALO_M_PER_POINT = 0.118;
    private static final int SAINT_MALO_STATION = 410;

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
    /** Extrêmes du modèle à Saint-Malo, port de calcul du coefficient estimé. */
    List<Extreme> reference = new ArrayList<>();
    /** Rapport marnage mesuré / marnage du modèle. */
    double scale = 1;
    boolean hasDatum;
    /** Hauteurs et heures déduites d'un marégraphe éloigné du port. */
    boolean approx;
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

    /** Coefficient estimé sur le marnage à Saint-Malo, ou -1. */
    int coefficient(long now) {
        for (int i = 1; i < reference.size(); i++) {
            if (reference.get(i).t > now) {
                double range = Math.abs(reference.get(i).v - reference.get(i - 1).v) * scale;
                return (int) Math.round(Math.max(20, Math.min(120, range / SAINT_MALO_M_PER_POINT)));
            }
        }
        return -1;
    }

    static TideData fetch(double lat, double lon, int stationId, JSONArray appTide, long now) throws IOException, JSONException {
        double[] far = stationId > 0 ? null : Spots.nearestGauge(lat, lon, 60);
        double farLat = far == null ? 48.6405 : far[1], farLon = far == null ? -2.0255 : far[2];
        String url = String.format(Locale.US,
                "https://marine-api.open-meteo.com/v1/marine?latitude=%.4f,48.6405,%.4f&longitude=%.4f,-2.0255,%.4f"
                        + "&hourly=sea_level_height_msl,wave_height,wave_period,wave_direction"
                        + "&timeformat=unixtime&timezone=GMT&past_days=2&forecast_days=3&cell_selection=sea",
                lat, farLat, lon, farLon);
        JSONArray both = new JSONArray(get(url));
        JSONObject spot = both.getJSONObject(0).getJSONObject("hourly");
        JSONObject ref = both.getJSONObject(1).getJSONObject("hourly");
        JSONArray time = spot.getJSONArray("time");
        JSONArray level = spot.getJSONArray("sea_level_height_msl");

        TideData d = new TideData();
        d.fetchedAt = now;
        JSONArray refTime = ref.getJSONArray("time"), refLevel = ref.getJSONArray("sea_level_height_msl");
        Fit local = stationId > 0 ? d.readGauge(stationId, time, level, now) : null;
        Fit saintMalo = stationId == SAINT_MALO_STATION ? local : d.readGauge(SAINT_MALO_STATION, refTime, refLevel, now);
        if (saintMalo != null) d.scale = saintMalo.scale;
        d.gaugeTime = 0;
        d.gaugeValue = Double.NaN;
        if (local != null) {
            d.hasDatum = local.complete;
            d.gaugeTime = local.lastTime;
            d.gaugeValue = local.lastValue;
        }
        Fit used = d.hasDatum ? local : null;
        double datum = used == null ? 0 : used.datum;
        if (far != null) {
            int farId = (int) far[0];
            JSONObject g = both.getJSONObject(2).getJSONObject("hourly");
            JSONArray gTime = g.getJSONArray("time"), gLevel = g.getJSONArray("sea_level_height_msl");
            Fit remote = farId == SAINT_MALO_STATION ? saintMalo : new TideData().readGauge(farId, gTime, gLevel, now);
            double gRange = spread(gLevel), lRange = spread(level);
            if (remote != null && remote.complete && gRange > 0 && lRange > 0) {
                used = remote;
                // Le niveau moyen au-dessus du zéro des cartes suit à peu près le marnage local.
                datum = remote.datum * Math.min(1.5, Math.max(0.6, lRange / gRange));
                d.hasDatum = true;
                d.approx = true;
            }
        }
        d.tide = extremes(time, level, 0);
        if (used != null) {
            List<Extreme> fitted = new ArrayList<>();
            for (Extreme e : d.tide) fitted.add(new Extreme(e.t + used.lag, e.v * used.scale + datum, e.high));
            d.tide = fitted;
        }
        // Les heures calculées par l'app priment ; seul le zéro des hauteurs reste estimé.
        if (appTide != null) {
            List<Extreme> fromApp = new ArrayList<>();
            for (int i = 0; i < appTide.length(); i++) {
                JSONArray e = appTide.getJSONArray(i);
                long t = e.getLong(0);
                if (t < now - 2 * DAY || t > now + 3 * DAY) continue;
                fromApp.add(new Extreme(t, e.getDouble(1) + datum, e.getInt(2) == 1));
            }
            if (fromApp.size() >= 4 && fromApp.get(fromApp.size() - 1).t > now + DAY / 2) d.tide = fromApp;
        }
        if (d.tide.size() < 2) throw new IOException("Pas de marée pour ce spot");
        d.reference = extremes(refTime, refLevel, 0);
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

    private static double spread(JSONArray level) throws JSONException {
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (int i = 0; i < level.length(); i++) {
            if (level.isNull(i)) continue;
            lo = Math.min(lo, level.getDouble(i));
            hi = Math.max(hi, level.getDouble(i));
        }
        return hi - lo;
    }

    /** Recalage du modèle sur un marégraphe. */
    private static final class Fit {
        boolean complete;
        double datum, scale = 1, lastValue = Double.NaN;
        long lag, lastTime;
    }

    /**
     * Compare les 13 dernières heures de mesures au modèle : décalage horaire (le modèle
     * peut avoir près d'une heure d'avance), zéro hydrographique et rapport de marnage.
     */
    private Fit readGauge(int stationId, JSONArray time, JSONArray level, long now) {
        try {
            SimpleDateFormat day = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            day.setTimeZone(TimeZone.getTimeZone("UTC"));
            String url = "https://services.data.shom.fr/maregraphie/observation/json/" + stationId
                    + "?sources=1&dtStart=" + day.format(new Date(now - 13 * HOUR)) + "&dtEnd=" + day.format(new Date(now + DAY));
            JSONArray obs = new JSONObject(get(url)).getJSONArray("data");
            SimpleDateFormat stamp = new SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.US);
            stamp.setTimeZone(TimeZone.getTimeZone("UTC"));
            Fit fit = new Fit();
            List<long[]> times = new ArrayList<>();
            List<Double> values = new ArrayList<>();
            double oLo = Double.MAX_VALUE, oHi = -Double.MAX_VALUE;
            long first = Long.MAX_VALUE, last = 0, kept = 0;
            for (int k = 0; k < obs.length(); k++) {
                JSONObject o = obs.getJSONObject(k);
                if (o.isNull("value")) continue;
                long t = stamp.parse(o.getString("timestamp").replace('-', '/')).getTime();
                double v = o.getDouble("value");
                if (t > now + 600_000) continue;
                if (t > fit.lastTime) {
                    fit.lastTime = t;
                    fit.lastValue = v;
                }
                if (t < now - (long) (12.42 * HOUR) || t - kept < 300_000) continue;
                kept = t;
                times.add(new long[]{t});
                values.add(v);
                oLo = Math.min(oLo, v);
                oHi = Math.max(oHi, v);
                first = Math.min(first, t);
                last = Math.max(last, t);
            }
            if (times.size() <= 30 || last - first <= 11 * HOUR) return fit;
            double best = Double.MAX_VALUE;
            for (long lag = -120 * 60_000L; lag <= 120 * 60_000L; lag += 300_000L) {
                double n = 0, sm = 0, so = 0, smm = 0, soo = 0, smo = 0, mLo = Double.MAX_VALUE, mHi = -Double.MAX_VALUE;
                for (int k = 0; k < times.size(); k++) {
                    double m = modelAt(time, level, times.get(k)[0] - lag);
                    if (Double.isNaN(m)) continue;
                    double v = values.get(k);
                    n++;
                    sm += m;
                    so += v;
                    smm += m * m;
                    soo += v * v;
                    smo += m * v;
                    mLo = Math.min(mLo, m);
                    mHi = Math.max(mHi, m);
                }
                if (n <= 30) continue;
                double vm = smm / n - (sm / n) * (sm / n), vo = soo / n - (so / n) * (so / n);
                if (vm <= 0 || vo <= 0) continue;
                double miss = 1 - (smo / n - (sm / n) * (so / n)) / Math.sqrt(vm * vo);
                if (miss < best) {
                    best = miss;
                    fit.complete = true;
                    fit.lag = lag;
                    fit.datum = (so - sm) / n;
                    if (mHi - mLo > 1) fit.scale = Math.min(2, Math.max(0.5, (oHi - oLo) / (mHi - mLo)));
                }
            }
            return fit;
        } catch (IOException | JSONException | ParseException e) {
            return null; // marégraphe indisponible : on garde le modèle brut
        }
    }

    private static double modelAt(JSONArray time, JSONArray level, long t) throws JSONException {
        long t0 = time.getLong(0) * 1000;
        int i = (int) ((t - t0) / HOUR);
        if (t < t0 || i + 1 >= time.length() || level.isNull(i) || level.isNull(i + 1)) return Double.NaN;
        double f = (t - t0 - i * HOUR) / (double) HOUR;
        return level.getDouble(i) + (level.getDouble(i + 1) - level.getDouble(i)) * f;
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
        o.put("at", fetchedAt).put("datum", hasDatum).put("waves", waves).put("scale", scale).put("approx", approx);
        o.put("tide", pack(tide)).put("reference", pack(reference));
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
        d.reference = unpack(o.getJSONArray("reference"));
        d.scale = o.optDouble("scale", 1);
        d.approx = o.optBoolean("approx");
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
