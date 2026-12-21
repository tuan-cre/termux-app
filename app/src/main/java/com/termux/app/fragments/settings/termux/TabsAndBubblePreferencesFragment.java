package com.termux.app.fragments.settings.termux;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;

import androidx.annotation.Keep;
import androidx.preference.Preference;
import androidx.preference.PreferenceDataStore;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceManager;
import androidx.preference.SwitchPreferenceCompat;

import com.termux.R;
import com.termux.app.terminal.TermuxBubbleNotification;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;

@Keep
public class TabsAndBubblePreferencesFragment extends PreferenceFragmentCompat {

    private static final String[] BUBBLE_DEPENDENT_KEYS = {
        "bubble_auto_show_on_exit", "bubble_show_tabs", "bubble_show_extra_keys",
        "bubble_auto_keyboard", "bubble_height_percent", "bubble_show_now"
    };

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        Context context = getContext();
        if (context == null) return;

        PreferenceManager preferenceManager = getPreferenceManager();
        preferenceManager.setPreferenceDataStore(TabsAndBubblePreferencesDataStore.getInstance(context));

        setPreferencesFromResource(R.xml.termux_tabs_bubble_preferences, rootKey);

        SwitchPreferenceCompat bubbleEnabled = findPreference("bubble_terminal_enabled");
        if (bubbleEnabled != null) {
            bubbleEnabled.setOnPreferenceChangeListener((preference, newValue) -> {
                boolean enabled = newValue instanceof Boolean && (Boolean) newValue;
                setBubbleDependentsEnabled(enabled);
                return true;
            });
        }

        Preference showNow = findPreference("bubble_show_now");
        if (showNow != null) {
            showNow.setOnPreferenceClickListener(preference -> {
                Context ctx = getContext();
                if (ctx == null) return true;
                TermuxBubbleNotification.showBubbleNotification(ctx);
                Logger.showToast(ctx, getString(R.string.bubble_notification_text), true);
                return true;
            });
        }

        Preference androidSettings = findPreference("bubble_open_android_settings");
        if (androidSettings != null) {
            androidSettings.setOnPreferenceClickListener(preference -> {
                openAndroidBubbleSettings();
                return true;
            });
        }

        // Sync dependent preferences with the stored bubble enabled state.
        if (getListView() != null)
            getListView().post(this::updateBubbleDependentsFromStoredState);
    }

    @Override
    public void onResume() {
        super.onResume();
        updateBubbleDependentsFromStoredState();
    }

    private void updateBubbleDependentsFromStoredState() {
        Context context = getContext();
        if (context == null) return;
        TermuxAppSharedPreferences preferences = TermuxAppSharedPreferences.build(context);
        if (preferences == null) return;
        setBubbleDependentsEnabled(preferences.isBubbleTerminalEnabled());
    }

    private void setBubbleDependentsEnabled(boolean enabled) {
        for (String key : BUBBLE_DEPENDENT_KEYS) {
            Preference preference = findPreference(key);
            if (preference != null) preference.setEnabled(enabled);
        }
    }

    private void openAndroidBubbleSettings() {
        Context context = getContext();
        if (context == null) return;

        try {
            Intent intent;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                intent = new Intent(Settings.ACTION_APP_NOTIFICATION_BUBBLE_SETTINGS);
                intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName());
            } else {
                intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName());
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            try {
                Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.getPackageName(), null));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
            } catch (Exception e2) {
                Logger.logStackTraceWithMessage("TabsAndBubblePreferencesFragment", "Failed to open Android bubble settings", e2);
            }
        }
    }

}

class TabsAndBubblePreferencesDataStore extends PreferenceDataStore {

    private final TermuxAppSharedPreferences mPreferences;

    private static TabsAndBubblePreferencesDataStore mInstance;

    private TabsAndBubblePreferencesDataStore(Context context) {
        mPreferences = TermuxAppSharedPreferences.build(context, true);
    }

    public static synchronized TabsAndBubblePreferencesDataStore getInstance(Context context) {
        if (mInstance == null) {
            mInstance = new TabsAndBubblePreferencesDataStore(context);
        }
        return mInstance;
    }



    @Override
    public void putBoolean(String key, boolean value) {
        if (mPreferences == null || key == null) return;

        switch (key) {
            case "show_session_tabs":
                mPreferences.setShowSessionTabs(value);
                break;
            case "bubble_terminal_enabled":
                mPreferences.setBubbleTerminalEnabled(value);
                break;
            case "bubble_auto_show_on_exit":
                mPreferences.setBubbleAutoShowOnExit(value);
                break;
            case "bubble_show_tabs":
                mPreferences.setBubbleShowTabs(value);
                break;
            case "bubble_show_extra_keys":
                mPreferences.setBubbleShowExtraKeys(value);
                break;
            case "bubble_auto_keyboard":
                mPreferences.setBubbleAutoKeyboard(value);
                break;
            default:
                break;
        }
    }

    @Override
    public boolean getBoolean(String key, boolean defValue) {
        if (mPreferences == null || key == null) return defValue;

        switch (key) {
            case "show_session_tabs":
                return mPreferences.shouldShowSessionTabs();
            case "bubble_terminal_enabled":
                return mPreferences.isBubbleTerminalEnabled();
            case "bubble_auto_show_on_exit":
                return mPreferences.shouldBubbleAutoShowOnExit();
            case "bubble_show_tabs":
                return mPreferences.shouldBubbleShowTabs();
            case "bubble_show_extra_keys":
                return mPreferences.shouldBubbleShowExtraKeys();
            case "bubble_auto_keyboard":
                return mPreferences.shouldBubbleAutoKeyboard();
            default:
                return defValue;
        }
    }



    @Override
    public void putString(String key, String value) {
        if (mPreferences == null || key == null) return;

        if ("bubble_height_percent".equals(key)) {
            try {
                mPreferences.setBubbleHeightPercent(Integer.parseInt(value));
            } catch (NumberFormatException e) {
                // ignore invalid value, keep previous/default
            }
        }
    }

    @Override
    public String getString(String key, String defValue) {
        if (mPreferences == null || key == null) return defValue;

        if ("bubble_height_percent".equals(key))
            return String.valueOf(mPreferences.getBubbleHeightPercent());
        return defValue;
    }

}
