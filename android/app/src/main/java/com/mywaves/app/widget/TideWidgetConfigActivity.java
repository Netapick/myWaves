package com.mywaves.app.widget;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/** Choix du spot, à la pose du widget ou par « Reconfigurer ». */
public class TideWidgetConfigActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setResult(RESULT_CANCELED);
        int id = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish();
            return;
        }
        setTitle("Choisir un spot");
        List<JSONObject> spots = Spots.all(this);
        List<String> names = new ArrayList<>();
        for (JSONObject s : spots) names.add(s.optString("name"));
        ListView list = new ListView(this);
        list.setFitsSystemWindows(true);
        list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, names));
        list.setOnItemClickListener((parent, view, position, rowId) -> {
            TideWidgetProvider.prefs(this).edit()
                    .putString("spot_" + id, spots.get(position).toString())
                    .remove("data_" + id)
                    .apply();
            sendBroadcast(new Intent(this, TideWidgetProvider.class)
                    .setAction(TideWidgetProvider.ACTION_REFRESH)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id));
            setResult(RESULT_OK, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id));
            finish();
        });
        setContentView(list);
    }
}
