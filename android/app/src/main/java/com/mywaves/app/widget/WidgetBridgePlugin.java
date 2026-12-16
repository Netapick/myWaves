package com.mywaves.app.widget;

import android.content.Intent;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/** Pont app ↔ widget : reçoit la liste des spots, signale le spot touché sur le widget. */
@CapacitorPlugin(name = "WidgetBridge")
public class WidgetBridgePlugin extends Plugin {
    @Override
    public void load() {
        emit(getActivity().getIntent());
    }

    @Override
    protected void handleOnNewIntent(Intent intent) {
        super.handleOnNewIntent(intent);
        emit(intent);
    }

    private void emit(Intent intent) {
        if (intent == null) return;
        String spotId = intent.getStringExtra(TideWidgetProvider.EXTRA_SPOT_ID);
        if (spotId == null) return;
        intent.removeExtra(TideWidgetProvider.EXTRA_SPOT_ID);
        JSObject data = new JSObject();
        data.put("spotId", spotId);
        // Conservé jusqu'à ce que le JS écoute (démarrage à froid).
        notifyListeners("openSpot", data, true);
    }

    @PluginMethod
    public void setSpots(PluginCall call) {
        JSArray spots = call.getArray("spots");
        if (spots == null) {
            call.reject("spots manquant");
            return;
        }
        TideWidgetProvider.prefs(getContext()).edit().putString("spots", spots.toString())
                .putFloat("sill", call.getFloat("sillHeightM", 2f))
                .putFloat("sillAlert", call.getFloat("sillAlertClearanceM", 0.5f))
                .apply();
        getContext().sendBroadcast(new Intent(getContext(), TideWidgetProvider.class)
                .setAction(TideWidgetProvider.ACTION_REFRESH));
        call.resolve();
    }
}
