package com.mywaves.app.widget;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** Spots proposés au widget : ceux envoyés par l'app, ou les deux spots d'origine. */
final class Spots {
    private static final String SEED = "[{\"id\":\"saint-malo-sablons\",\"name\":\"Anse des Sablons — Saint-Malo\","
            + "\"latitude\":48.634,\"longitude\":-2.0086,\"shomStationId\":410},"
            + "{\"id\":\"saint-cast-le-guildo\",\"name\":\"Saint-Cast-le-Guildo\","
            + "\"latitude\":48.6408354,\"longitude\":-2.2449483}]";

    private Spots() {}

    /** Marégraphes SHOM : identifiant, latitude, longitude. */
    private static final double[][] GAUGES = {
            {13, 49.6514, -1.6355}, {410, 48.6405, -2.0255}, {506, 48.6475, -2.8181}, {54, 48.7184, -3.9657},
            {3, 48.3829, -4.495}, {152, 48.3591, -4.7808}, {6305, 48.0216, -4.5376}, {160, 47.8735, -3.9072},
            {6349, 47.7375, -3.3545}, {71, 47.6443, -3.4459}, {185, 47.5427, -2.8952}, {37, 47.2669, -2.2016},
            {198, 47.0249, -2.2989}, {62, 46.4974, -1.7935}, {34, 46.1585, -1.2206}};

    /** Marégraphe à moins de 12 km, ou 0. */
    static int gaugeNear(double lat, double lon) {
        int best = 0;
        double bestKm = 12;
        for (double[] g : GAUGES) {
            double km = 111 * Math.hypot(g[1] - lat, (g[2] - lon) * Math.cos(Math.toRadians(lat)));
            if (km < bestKm) {
                bestKm = km;
                best = (int) g[0];
            }
        }
        return best;
    }

    /** Marégraphe le plus proche à moins de maxKm : {id, latitude, longitude}, ou null. */
    static double[] nearestGauge(double lat, double lon, double maxKm) {
        double[] best = null;
        double bestKm = maxKm;
        for (double[] g : GAUGES) {
            double km = 111 * Math.hypot(g[1] - lat, (g[2] - lon) * Math.cos(Math.toRadians(lat)));
            if (km < bestKm) {
                bestKm = km;
                best = g;
            }
        }
        return best;
    }

    /** Recherche d'un lieu par son nom. Appel réseau. */
    static List<JSONObject> search(String query) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("https://geocoding-api.open-meteo.com/v1/search?count=10&language=fr&format=json&name="
                + URLEncoder.encode(query, "UTF-8")).openConnection();
        c.setConnectTimeout(6000);
        c.setReadTimeout(6000);
        try {
            if (c.getResponseCode() != 200) throw new IllegalStateException("HTTP " + c.getResponseCode());
            StringBuilder body = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) body.append(line);
            }
            List<JSONObject> out = new ArrayList<>();
            JSONArray results = new JSONObject(body.toString()).optJSONArray("results");
            for (int i = 0; results != null && i < results.length(); i++) {
                JSONObject x = results.getJSONObject(i);
                double lat = x.getDouble("latitude"), lon = x.getDouble("longitude");
                String name = x.optString("name", query);
                String region = x.optString("admin1", ""), country = x.optString("country", "");
                String where = region.isEmpty() ? country : country.isEmpty() ? region : region + ", " + country;
                JSONObject spot = new JSONObject()
                        .put("id", "search:" + lat + "," + lon)
                        .put("name", name)
                        .put("label", where.isEmpty() ? name : name + " — " + where)
                        .put("latitude", lat).put("longitude", lon);
                int gauge = gaugeNear(lat, lon);
                if (gauge > 0) spot.put("shomStationId", gauge);
                out.add(spot);
            }
            return out;
        } finally {
            c.disconnect();
        }
    }

    static List<JSONObject> all(Context context) {
        String json = TideWidgetProvider.prefs(context).getString("spots", SEED);
        List<JSONObject> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) out.add(a.getJSONObject(i));
        } catch (JSONException e) {
            out.clear();
        }
        if (out.isEmpty()) out.add(defaultSpot());
        return out;
    }

    /** PM/BM calculées par l'app pour ce spot, ou null. */
    static JSONArray appTide(Context context, String id) {
        for (JSONObject s : all(context)) {
            if (id.equals(s.optString("id"))) return s.optJSONArray("appTide");
        }
        return null;
    }

    static JSONObject defaultSpot() {
        try {
            return new JSONArray(SEED).getJSONObject(0);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static JSONObject parse(String json) {
        if (json == null) return null;
        try {
            return new JSONObject(json);
        } catch (JSONException e) {
            return null;
        }
    }
}
