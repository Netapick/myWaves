package com.mywaves.app.widget;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Spots proposés au widget : ceux envoyés par l'app, ou les deux spots d'origine. */
final class Spots {
    private static final String SEED = "[{\"id\":\"saint-malo-sablons\",\"name\":\"Anse des Sablons — Saint-Malo\","
            + "\"latitude\":48.634,\"longitude\":-2.0086,\"shomStationId\":410},"
            + "{\"id\":\"saint-cast-le-guildo\",\"name\":\"Saint-Cast-le-Guildo\","
            + "\"latitude\":48.6408354,\"longitude\":-2.2449483}]";

    private Spots() {}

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
