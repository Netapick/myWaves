package com.mywaves.app.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;
import com.mywaves.app.MainActivity;
import com.mywaves.app.R;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONException;
import org.json.JSONObject;

/** Widget d'écran d'accueil : marée et vagues d'un spot de myWaves. */
public class TideWidgetProvider extends AppWidgetProvider {
    static final String PREFS = "mywaves_widget";
    static final String ACTION_REFRESH = "com.mywaves.app.widget.REFRESH";
    public static final String EXTRA_SPOT_ID = "com.mywaves.app.widget.SPOT_ID";

    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        update(context, ids, true, goAsync());
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
        update(context, new int[]{id}, false, goAsync());
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (ACTION_REFRESH.equals(intent.getAction())) {
            int id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
            int[] ids = id != AppWidgetManager.INVALID_APPWIDGET_ID ? new int[]{id}
                    : AppWidgetManager.getInstance(context).getAppWidgetIds(new ComponentName(context, TideWidgetProvider.class));
            update(context, ids, true, goAsync());
        } else {
            super.onReceive(context, intent);
        }
    }

    @Override
    public void onDeleted(Context context, int[] ids) {
        SharedPreferences.Editor e = prefs(context).edit();
        for (int id : ids) e.remove("spot_" + id).remove("data_" + id);
        e.apply();
    }

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static void update(Context context, int[] ids, boolean network, BroadcastReceiver.PendingResult pending) {
        final Context app = context.getApplicationContext();
        WORK.execute(() -> {
            try {
                for (int id : ids) render(app, id, network);
            } finally {
                if (pending != null) pending.finish();
            }
        });
    }

    static void render(Context context, int id, boolean network) {
        SharedPreferences prefs = prefs(context);
        JSONObject spot = Spots.parse(prefs.getString("spot_" + id, null));
        if (spot == null) spot = Spots.defaultSpot();
        String spotId = spot.optString("id");
        long now = System.currentTimeMillis();

        TideData data = null;
        String message = "Chargement…";
        try {
            String cached = prefs.getString("data_" + id, null);
            if (cached != null) data = TideData.fromJson(cached);
        } catch (JSONException e) {
            data = null;
        }
        if (network || data == null) {
            try {
                data = TideData.fetch(spot.optDouble("latitude"), spot.optDouble("longitude"),
                        spot.optInt("shomStationId", 0),
                        Spots.appTide(context, spotId), now);
                prefs.edit().putString("data_" + id, data.toJson()).apply();
            } catch (Exception e) {
                message = "Marées indisponibles";
            }
        }

        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        Bundle o = manager.getAppWidgetOptions(id);
        boolean landscape = context.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        int w = o.getInt(landscape ? AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH : AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH);
        int h = o.getInt(landscape ? AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT : AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT);
        if (w <= 0) w = 340;
        if (h <= 0) h = 190;
        w = Math.min(700, Math.max(110, w));
        h = Math.min(700, Math.max(90, h));
        // Plafonne la taille du bitmap envoyé au lanceur (limite de transaction Android).
        float scale = Math.min(context.getResources().getDisplayMetrics().density, (float) Math.sqrt(900_000.0 / (w * h)));

        String name = "saint-malo-sablons".equals(spotId) ? "Les Sablons"
                : spot.optString("name", "myWaves").split(" — ")[0];
        boolean night = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.tide_widget);
        TideRenderer renderer = new TideRenderer(night, "saint-malo-sablons".equals(spotId) ? prefs.getFloat("sill", 2f) : Double.NaN, prefs.getFloat("sillAlert", 0.5f));
        android.graphics.Bitmap image = renderer.draw(w, h, scale, name, data, message, now);
        if (renderer.alarm) {
            // Deux images à envoyer au lanceur : moitié moins de pixels chacune.
            float half = Math.min(scale, (float) Math.sqrt(450_000.0 / (w * h)));
            views.setImageViewBitmap(R.id.tide_blink_on, renderer.draw(w, h, half, name, data, message, now));
            renderer.blinkOff = true;
            views.setImageViewBitmap(R.id.tide_blink_off, renderer.draw(w, h, half, name, data, message, now));
        } else {
            views.setImageViewBitmap(R.id.tide_image, image);
        }
        views.setViewVisibility(R.id.tide_image, renderer.alarm ? View.INVISIBLE : View.VISIBLE);
        views.setViewVisibility(R.id.tide_blink, renderer.alarm ? View.VISIBLE : View.GONE);
        views.setContentDescription(R.id.tide_image, "Marée et vagues, " + name);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        Intent open = new Intent(context, MainActivity.class)
                .setAction(Intent.ACTION_VIEW)
                .setData(Uri.parse("mywaves-widget://spot/" + Uri.encode(spotId)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        // Un port trouvé par recherche n'existe pas dans l'app : on ouvre simplement l'app.
        if (!spotId.startsWith("search:")) open.putExtra(EXTRA_SPOT_ID, spotId);
        PendingIntent openApp = PendingIntent.getActivity(context, id, open, flags);
        views.setOnClickPendingIntent(R.id.tide_image, openApp);
        views.setOnClickPendingIntent(R.id.tide_blink, openApp);
        Intent port = new Intent(context, TideWidgetConfigActivity.class)
                .setData(Uri.parse("mywaves-widget://port/" + id))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        views.setOnClickPendingIntent(R.id.tide_port, PendingIntent.getActivity(context, id, port, flags));
        Intent refresh = new Intent(context, TideWidgetProvider.class)
                .setAction(ACTION_REFRESH)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        views.setOnClickPendingIntent(R.id.tide_refresh, PendingIntent.getBroadcast(context, id, refresh, flags));
        manager.updateAppWidget(id, views);
    }
}
