package com.mywaves.app.widget;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/** Choix du port : recherche libre ou spots de myWaves. S'ouvre à la pose et en touchant le nom du port. */
public class TideWidgetConfigActivity extends Activity {
    private final List<JSONObject> shown = new ArrayList<>();
    private ArrayAdapter<String> adapter;
    private TextView status;
    private int searchId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setResult(RESULT_CANCELED);
        int id = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish();
            return;
        }
        setTitle("Choisir un port");
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);

        EditText field = new EditText(this);
        field.setHint("Rechercher un port (ex. Granville)");
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setSingleLine(true);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        field.setOnEditorActionListener((v, action, event) -> {
            search(field.getText().toString().trim());
            return true;
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(pad, pad / 2, pad, pad / 2);
        root.addView(field, lp);

        status = new TextView(this);
        status.setPadding(pad, 0, pad, pad / 2);
        root.addView(status);

        ListView list = new ListView(this);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>());
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, rowId) -> {
            TideWidgetProvider.prefs(this).edit()
                    .putString("spot_" + id, shown.get(position).toString())
                    .remove("data_" + id)
                    .apply();
            sendBroadcast(new Intent(this, TideWidgetProvider.class)
                    .setAction(TideWidgetProvider.ACTION_REFRESH)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id));
            setResult(RESULT_OK, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id));
            finish();
        });
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        show("Mes spots", Spots.all(this));
    }

    private void show(String label, List<JSONObject> spots) {
        status.setText(label);
        shown.clear();
        shown.addAll(spots);
        adapter.clear();
        for (JSONObject s : spots) adapter.add(s.optString("label", s.optString("name")));
    }

    private void search(String query) {
        final int mine = ++searchId;
        if (query.isEmpty()) {
            show("Mes spots", Spots.all(this));
            return;
        }
        status.setText("Recherche…");
        new Thread(() -> {
            List<JSONObject> found = null;
            try {
                found = Spots.search(query);
            } catch (Exception e) {
                // found reste null : message d'erreur ci-dessous
            }
            final List<JSONObject> result = found;
            runOnUiThread(() -> {
                if (mine != searchId || isDestroyed()) return;
                if (result == null) status.setText("Recherche indisponible, vérifiez la connexion");
                else show(result.isEmpty() ? "Aucun résultat" : "Résultats", result);
            });
        }).start();
    }
}
