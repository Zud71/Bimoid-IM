package ru.ivansuper.bimoidim;

import android.os.Bundle;
import android.preference.DialogPreference;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.PreferenceActivity;
import android.preference.PreferenceCategory;
import android.preference.PreferenceScreen;
import android.util.Log;
import android.view.View;
import android.app.Dialog;
import android.view.View;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import ru.ivansuper.locale.Locale;

public class SettingsActivity extends PreferenceActivity {
    public static SettingsActivity static_instance;
    public static PreferenceScreen static_instance_preference_screen;

@Override
public void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    setVolumeControlStream(0x3);
    addPreferencesFromResource(R.xml.prefs);

    // Отступы для основного экрана настроек (это уже работает)
    applySystemBarInsets(findViewById(android.R.id.content));
}

/**
 * Вызывается при клике по любому пункту настроек,
 * включая пункты внутри вложенных экранов-диалогов.
 */
@Override
public boolean onPreferenceTreeClick(PreferenceScreen preferenceScreen, Preference preference) {
    if (preference instanceof PreferenceScreen) {
        // Вложенный PreferenceScreen к этому моменту уже показал свой диалог
        Dialog dialog = ((PreferenceScreen) preference).getDialog();
        if (dialog != null) {
            // Падинг ставим на decorView, чтобы уехал вниз и заголовок диалога тоже
            applySystemBarInsets(dialog.getWindow().getDecorView());
        }
    }
    return super.onPreferenceTreeClick(preferenceScreen, preference);
}

/**
 * Универсальный helper: сдвигает содержимое окна внутрь безопасной зоны.
 * Можно вызывать для любого окна (активность, диалог, попап).
 */
public static void applySystemBarInsets(View target) {
    if (target == null) return;
    ViewCompat.setOnApplyWindowInsetsListener(target, (v, insets) -> {
        Insets bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars()
                        | WindowInsetsCompat.Type.displayCutout());
        v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
        return WindowInsetsCompat.CONSUMED;
    });
    ViewCompat.requestApplyInsets(target);
}

    @Override
    public void onResume() {
        super.onResume();
        static_instance = this;
    }

    @Override
    public void onPause() {
        super.onPause();
    }

    @Override
    public void setPreferenceScreen(PreferenceScreen preferenceScreen) {
        super.setPreferenceScreen(preferenceScreen);
        static_instance_preference_screen = preferenceScreen;
        for (int i = 0; i < preferenceScreen.getPreferenceCount(); i++) {
            Preference p = preferenceScreen.getPreference(i);
            proceedPreference(p);
            try {
                PreferenceScreen s = (PreferenceScreen) p;
                for (int j = 0; j < s.getPreferenceCount(); j++) {
                    Preference pp = s.getPreference(j);
                    proceedPreference(pp);
                }
            } catch (Exception e) {
            }
        }
    }

    private void proceedPreference(Preference preference) {
        String p = preference.getKey();
        String title = Locale.getStringResourceByName("s_" + p);
        if (!(preference instanceof PreferenceCategory))
            preference.setLayoutResource(R.layout.preference_item);
        try {
            DialogPreference dp = (DialogPreference) preference;
            String msg = Locale.getStringResourceByName("s_" + p + "_msg");
            if (!msg.equals("null"))
                dp.setDialogMessage(msg);
            dp.setTitle(title);
            dp.setPositiveButtonText(getString(R.string.s_ok));
            dp.setNegativeButtonText(getString(R.string.s_cancel));
        } catch (ClassCastException e) {
        }
        try {
            ListPreference lp = (ListPreference) preference;
            lp.setDialogTitle(title);
            lp.setPositiveButtonText(getString(R.string.s_ok));
            lp.setNegativeButtonText(getString(R.string.s_cancel));
        } catch (ClassCastException e) {
        }
        if (title.equals("null")) return;
        preference.setTitle(title);
        String desc = Locale.getStringResourceByName("s_" + p + "_desc");
        if (desc.equals("null")) return;
        preference.setSummary(desc);
    }

    public static void update() {
        Log.e("Preferences", "static_instance_preference_screen is null: " + (static_instance_preference_screen == null));
        Log.e("Preferences", "static_instance is null: " + (static_instance == null));
        if (static_instance_preference_screen != null)
            static_instance.setPreferenceScreen(static_instance_preference_screen);
        if (static_instance != null) static_instance.onContentChanged();
    }

}
