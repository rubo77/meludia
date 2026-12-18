package org.screenlite.webkiosk;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public class SettingsActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("Meludia Login");

        int padding = dp(24);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(padding, padding, padding, padding);

        TextView description = new TextView(this);
        description.setText("Zugangsdaten für web.meludia.com");
        description.setTextSize(18);
        content.addView(description);

        EditText usernameInput = input("E-Mail-Adresse oder Benutzername");
        usernameInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        usernameInput.setText(MeludiaSettings.username(this));
        content.addView(usernameInput);

        EditText passwordInput = input("Passwort");
        passwordInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passwordInput.setText(MeludiaSettings.password(this));
        content.addView(passwordInput);

        CheckBox showPassword = new CheckBox(this);
        showPassword.setText("Passwort anzeigen");
        showPassword.setOnCheckedChangeListener((buttonView, isChecked) -> {
            passwordInput.setInputType(
                isChecked
                    ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
            );
            passwordInput.setSelection(passwordInput.getText().length());
        });
        content.addView(showPassword);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        Button cancel = new Button(this);
        cancel.setText("Abbrechen");
        cancel.setOnClickListener(v -> finish());
        Button save = new Button(this);
        save.setText("Speichern");
        save.setOnClickListener(v -> {
            MeludiaSettings.save(this, usernameInput.getText().toString(), passwordInput.getText().toString());
            finish();
        });
        buttons.addView(cancel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        buttons.addView(save, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        content.addView(buttons);

        CacheProxy.init(this);
        TextView cacheStatus = new TextView(this);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        statusParams.topMargin = dp(24);
        cacheStatus.setLayoutParams(statusParams);
        content.addView(cacheStatus);

        Button clearCache = new Button(this);
        clearCache.setText("Offline-Cache leeren");
        LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        clearParams.topMargin = dp(8);
        clearCache.setLayoutParams(clearParams);
        content.addView(clearCache);

        Runnable refreshStatus = () -> {
            long size = CacheProxy.cache() != null ? CacheProxy.cache().totalSize() : 0;
            int files = CacheProxy.cache() != null ? CacheProxy.cache().fileCount() : 0;
            cacheStatus.setText(
                "Soundfiles in der App: " + Soundfiles.count(this) + "\n"
                    + "Offline-Cache: " + (size / (1024 * 1024)) + " MB in " + files + " Dateien\n"
                    + Prefetcher.get(this).statusText()
            );
        };
        refreshStatus.run();
        clearCache.setOnClickListener(v -> {
            if (CacheProxy.cache() != null) {
                CacheProxy.cache().clear();
            }
            Prefetcher.get(this).resetProgress();
            refreshStatus.run();
        });

        ScrollView scrollView = new ScrollView(this);
        scrollView.addView(content);
        setContentView(scrollView);
    }

    private EditText input(String hint) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setSingleLine(true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        params.topMargin = dp(18);
        input.setLayoutParams(params);
        return input;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }
}
