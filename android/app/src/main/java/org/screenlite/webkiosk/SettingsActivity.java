package org.screenlite.webkiosk;

import android.app.Activity;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public class SettingsActivity extends Activity {

    private boolean resetArmed;
    private long resetArmedAt;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("Meludia Einstellungen");

        int padding = dp(24);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(padding, padding, padding, padding);

        TextView description = new TextView(this);
        description.setText("Offline-Kiosk: kein Konto, kein Netz, Fortschritt nur auf diesem Gerät.");
        description.setTextSize(16);
        content.addView(description);

        TextView status = new TextView(this);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        statusParams.topMargin = dp(20);
        status.setLayoutParams(statusParams);
        status.setTextSize(15);
        content.addView(status);

        Button resetButton = new Button(this);
        resetButton.setText("Fortschritt zurücksetzen");
        LinearLayout.LayoutParams resetParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        resetParams.topMargin = dp(20);
        resetButton.setLayoutParams(resetParams);
        content.addView(resetButton);

        TextView resetHint = new TextView(this);
        resetHint.setTextSize(13);
        content.addView(resetHint);

        Runnable refresh = () -> {
            int sounds = Payload.countBelow(this, "audio");
            int playlists = Payload.countBelow(this, "playlists");
            int pages = Payload.countBelow(this, "de");
            int assets = Payload.countBelow(this, "assets") + Payload.countBelow(this, "js") + Payload.countBelow(this, "css");
            status.setText(
                "Provisionierung:\n"
                    + "Sounds: " + sounds + "\n"
                    + "Playlists: " + playlists + "\n"
                    + "Seiten: " + pages + "\n"
                    + "Assets: " + assets + "\n"
                    + "\nFortschritt: " + LocalProgress.countCompleted() + " Übungen abgeschlossen"
                    + "\n\nUpstream-defekte Sounds: 5 Dateien in 3 Übungen (serverseitig defekt)."
                    + "\nBetroffene Runden werden durch intakte ersetzt: "
                    + PlaylistRepairer.substitutedRounds() + " bisher in dieser Sitzung"
            );
            if (resetArmed && System.currentTimeMillis() - resetArmedAt > 3_000) {
                resetArmed = false;
                resetButton.setText("Fortschritt zurücksetzen");
                resetHint.setText("");
            }
        };
        refresh.run();

        resetButton.setOnClickListener(v -> {
            if (!resetArmed) {
                resetArmed = true;
                resetArmedAt = System.currentTimeMillis();
                resetButton.setText("Wirklich löschen? Nochmal tippen");
                resetHint.setText("Alle freigeschalteten Übungen und Sterne werden gelöscht.");
            } else {
                resetArmed = false;
                LocalProgress.reset();
                resetButton.setText("Fortschritt zurücksetzen");
                resetHint.setText("Fortschritt wurde gelöscht.");
            }
            refresh.run();
        });

        Button close = new Button(this);
        close.setText("Zurück zum Spiel");
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        closeParams.topMargin = dp(24);
        close.setLayoutParams(closeParams);
        close.setOnClickListener(v -> finish());
        content.addView(close);

        ScrollView scrollView = new ScrollView(this);
        scrollView.addView(content);
        setContentView(scrollView);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }
}
