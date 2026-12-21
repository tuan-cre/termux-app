package com.termux.app;

import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.termux.R;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.shared.view.KeyboardUtils;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TextStyle;
import com.termux.view.TerminalView;
import com.termux.view.TerminalViewClient;

import java.util.ArrayList;
import java.util.List;

/**
 * Terminal activity shown inside an Android bubble notification.
 * <p>
 * The terminal sessions themselves live in {@link TermuxService}, so they keep
 * running while the bubble is collapsed or dismissed. This activity only
 * attaches a {@link TerminalView} to the current session while expanded and
 * polls it for screen updates, since {@link TermuxService} supports a single
 * session client which remains owned by {@link TermuxActivity}.
 */
public class BubbleTerminalActivity extends AppCompatActivity implements ServiceConnection {

    private static final String LOG_TAG = "BubbleTerminalActivity";
    private static final long POLL_INTERVAL_MS = 250;

    private TerminalView mTerminalView;
    private TextView mTitleView;
    private HorizontalScrollView mSessionTabsScrollView;
    private LinearLayout mSessionTabsContainer;
    private TermuxService mTermuxService;
    private TermuxAppSharedPreferences mPreferences;
    private TerminalSession mCurrentSession;
    private String mLastHeaderText;
    private String mLastTabsSignature;
    private boolean mBound;

    private final Handler mPollHandler = new Handler(Looper.getMainLooper());
    private final Runnable mPollRunnable = new Runnable() {
        @Override
        public void run() {
            pollCurrentSession();
            mPollHandler.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    private final Runnable mShowKeyboardRunnable = () ->
        KeyboardUtils.showSoftKeyboard(BubbleTerminalActivity.this, mTerminalView);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_bubble_terminal);

        mPreferences = TermuxAppSharedPreferences.build(this);
        mTitleView = findViewById(R.id.bubble_terminal_title);
        mSessionTabsScrollView = findViewById(R.id.bubble_session_tabs_scroll_view);
        mSessionTabsContainer = findViewById(R.id.bubble_session_tabs_container);
        if (mSessionTabsScrollView != null && mPreferences != null && !mPreferences.shouldBubbleShowTabs())
            mSessionTabsScrollView.setVisibility(View.GONE);
        mTerminalView = findViewById(R.id.bubble_terminal_view);
        mTerminalView.setTerminalViewClient(new BubbleTerminalViewClient());
        // Create the terminal renderer/font before the first layout, otherwise
        // TerminalView.updateSize() crashes on a null renderer while no session
        // is attached yet (mirrors TermuxTerminalViewClient.onCreate()).
        mTerminalView.setTextSize(mPreferences != null ? mPreferences.getFontSize()
            : TermuxAppSharedPreferences.getDefaultFontSizes(this)[0]);

        findViewById(R.id.bubble_terminal_close_button).setOnClickListener(v -> finish());

        findViewById(R.id.bubble_terminal_settings_button).setOnClickListener(v ->
            startActivity(new Intent(BubbleTerminalActivity.this,
                com.termux.app.activities.SettingsActivity.class)));

        findViewById(R.id.bubble_terminal_fullscreen_button).setOnClickListener(v -> {
            // Launching with NEW_TASK collapses the bubble and opens the
            // full TermuxActivity (with tabs, drawer and extra keys) instead
            Intent intent = new Intent(BubbleTerminalActivity.this, TermuxActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        });

        setupExtraKeys();

        try {
            Intent serviceIntent = new Intent(this, TermuxService.class);
            startService(serviceIntent);
            if (!bindService(serviceIntent, this, 0))
                throw new RuntimeException("bindService() failed");
            mBound = true;
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Failed to start/bind TermuxService", e);
            Logger.showToast(this, getString(R.string.bubble_no_session_text), true);
            finish();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        mPollHandler.removeCallbacks(mPollRunnable);
        mPollHandler.post(mPollRunnable);
        if (mTerminalView != null && mPreferences != null && mPreferences.shouldBubbleAutoKeyboard())
            mTerminalView.postDelayed(mShowKeyboardRunnable, 400);
    }

    @Override
    protected void onPause() {
        super.onPause();
        mPollHandler.removeCallbacks(mPollRunnable);
        if (mTerminalView != null)
            mTerminalView.removeCallbacks(mShowKeyboardRunnable);
    }

    @Override
    protected void onDestroy() {
        mPollHandler.removeCallbacksAndMessages(null);
        if (mBound) {
            try {
                unbindService(this);
            } catch (Exception e) {
                // ignore.
            }
            mBound = false;
        }
        super.onDestroy();
    }

    @Override
    public void onServiceConnected(ComponentName componentName, IBinder service) {
        mTermuxService = ((TermuxService.LocalBinder) service).service;

        TerminalSession sessionToAttach = null;

        TermuxAppSharedPreferences preferences = TermuxAppSharedPreferences.build(this);
        if (preferences != null) {
            String storedHandle = preferences.getCurrentSession();
            if (storedHandle != null)
                sessionToAttach = mTermuxService.getTerminalSessionForHandle(storedHandle);
        }

        if (sessionToAttach == null) {
            TermuxSession lastSession = mTermuxService.getLastTermuxSession();
            if (lastSession != null)
                sessionToAttach = lastSession.getTerminalSession();
        }

        if (sessionToAttach == null) {
            Logger.showToast(this, getString(R.string.bubble_no_session_text), true);
            finish();
            return;
        }

        attachSession(sessionToAttach);
    }

    @Override
    public void onServiceDisconnected(ComponentName componentName) {
        mTermuxService = null;
        mCurrentSession = null;
        finish();
    }

    private void attachSession(TerminalSession session) {
        if (session == null || session == mCurrentSession) return;
        mCurrentSession = session;
        mTerminalView.attachSession(session);
        mTerminalView.requestFocus();
        updateBackgroundColor();
        // Remember the selection so the full-screen activity resumes the same session
        if (mPreferences != null)
            mPreferences.setCurrentSession(session.mHandle);
    }

    private void refreshSessionTabs(List<TerminalSession> sessions) {
        if (mSessionTabsContainer == null || mSessionTabsScrollView == null) return;
        if (mPreferences != null && !mPreferences.shouldBubbleShowTabs()) return;

        StringBuilder signature = new StringBuilder();
        for (TerminalSession session : sessions) {
            signature.append(session.mHandle).append('|')
                .append(session.mSessionName != null ? session.mSessionName : "").append('|')
                .append(session.getTitle() != null ? session.getTitle() : "").append('|')
                .append(session.isRunning()).append('|')
                .append(session == mCurrentSession).append(';');
        }
        String newSignature = signature.toString();
        if (newSignature.equals(mLastTabsSignature)) return;
        mLastTabsSignature = newSignature;

        mSessionTabsContainer.removeAllViews();
        View currentTabView = null;

        for (int i = 0; i < sessions.size(); i++) {
            final TerminalSession session = sessions.get(i);
            String displayName = !TextUtils.isEmpty(session.mSessionName) ? session.mSessionName : session.getTitle();
            String label = "[" + (i + 1) + "] " + (!TextUtils.isEmpty(displayName) ? displayName.trim() : "");

            boolean isCurrent = session == mCurrentSession;

            TextView tabView = new TextView(this);
            tabView.setText(label.trim());
            tabView.setSingleLine(true);
            tabView.setEllipsize(TextUtils.TruncateAt.END);
            tabView.setGravity(Gravity.CENTER);
            tabView.setTextSize(12);
            tabView.setTextColor(isCurrent ? Color.WHITE : Color.rgb(170, 170, 170));
            tabView.setPadding(dp(12), 0, dp(12), 0);
            tabView.setMinimumWidth(dp(48));
            tabView.setMaxWidth(dp(160));
            tabView.setContentDescription(label.trim());
            tabView.setBackgroundColor(isCurrent ? Color.rgb(33, 150, 243) : Color.rgb(38, 38, 38));

            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
            int margin = dp(3);
            params.setMargins(margin, dp(4), margin, dp(4));
            tabView.setLayoutParams(params);

            tabView.setOnClickListener(v -> attachSession(session));

            mSessionTabsContainer.addView(tabView);
            if (isCurrent) currentTabView = tabView;
        }

        if (currentTabView != null) {
            final View tabToScrollTo = currentTabView;
            mSessionTabsScrollView.post(() -> mSessionTabsScrollView.smoothScrollTo((int) tabToScrollTo.getX(), 0));
        }
    }

    private void pollCurrentSession() {
        if (mTermuxService == null || mTerminalView == null) return;

        final List<TerminalSession> sessionsSnapshot = new ArrayList<>();
        List<TermuxSession> sessions = mTermuxService.getTermuxSessions();
        if (sessions != null) {
            synchronized (mTermuxService) {
                for (TermuxSession session : sessions) {
                    if (session != null && session.getTerminalSession() != null)
                        sessionsSnapshot.add(session.getTerminalSession());
                }
            }
        }

        if (sessionsSnapshot.isEmpty()) {
            finish();
            return;
        }

        if (mCurrentSession == null || !sessionsSnapshot.contains(mCurrentSession)) {
            attachSession(sessionsSnapshot.get(sessionsSnapshot.size() - 1));
        }

        updateHeader(sessionsSnapshot);
        refreshSessionTabs(sessionsSnapshot);
        mTerminalView.onScreenUpdated();
    }

    private void updateHeader(List<TerminalSession> sessions) {
        if (mTitleView == null || mCurrentSession == null) return;

        int index = sessions.indexOf(mCurrentSession);
        String displayName = !TextUtils.isEmpty(mCurrentSession.mSessionName) ?
            mCurrentSession.mSessionName : mCurrentSession.getTitle();
        String header = "[" + (index + 1) + "] " +
            (!TextUtils.isEmpty(displayName) ? displayName.trim() + " " : "") +
            (!TextUtils.isEmpty(mCurrentSession.getCwd()) ? mCurrentSession.getCwd() : "") +
            (mCurrentSession.isRunning() ? "" : " (finished)");

        if (!header.equals(mLastHeaderText)) {
            mLastHeaderText = header;
            mTitleView.setText(header);
        }
    }

    private void updateBackgroundColor() {
        if (mCurrentSession != null && mCurrentSession.getEmulator() != null) {
            getWindow().getDecorView().setBackgroundColor(
                mCurrentSession.getEmulator().mColors.mCurrentColors[TextStyle.COLOR_INDEX_BACKGROUND]);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void setupExtraKeys() {
        LinearLayout container = findViewById(R.id.bubble_terminal_extra_keys_container);
        if (container == null) return;

        if (mPreferences != null && !mPreferences.shouldBubbleShowExtraKeys()) {
            View scrollView = findViewById(R.id.bubble_terminal_extra_keys_scroll_view);
            if (scrollView != null) scrollView.setVisibility(View.GONE);
            return;
        }

        String[] labels = {"ESC", "TAB", "↑", "↓", "←", "→", "PGUP", "PGDN", "HOME", "END", "^C", "^D", "^Z", "^L", "|"};
        byte[][] sequences = {
            {27}, {9},
            {27, '[', 'A'}, {27, '[', 'B'}, {27, '[', 'D'}, {27, '[', 'C'},
            {27, '[', '5', '~'}, {27, '[', '6', '~'},
            {27, '[', 'H'}, {27, '[', 'F'},
            {3}, {4}, {26}, {12}, {'|'}
        };

        for (int i = 0; i < labels.length; i++) {
            final byte[] sequence = sequences[i];
            TextView keyView = new TextView(this);
            keyView.setText(labels[i]);
            keyView.setTextColor(Color.WHITE);
            keyView.setTextSize(13);
            keyView.setGravity(Gravity.CENTER);
            keyView.setSingleLine(true);
            keyView.setFocusable(false);
            keyView.setPadding(dp(14), 0, dp(14), 0);
            keyView.setBackgroundColor(Color.rgb(34, 34, 34));
            keyView.setContentDescription(labels[i]);

            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
            int margin = dp(3);
            params.setMargins(margin, dp(4), margin, dp(4));
            keyView.setLayoutParams(params);

            keyView.setOnClickListener(v -> {
                if (mCurrentSession != null)
                    mCurrentSession.write(sequence, 0, sequence.length);
            });

            container.addView(keyView);
        }
    }


    private class BubbleTerminalViewClient implements TerminalViewClient {

        @Override
        public float onScale(float scale) {
            return scale;
        }

        @Override
        public void onSingleTapUp(MotionEvent e) {
            // Toggle the keyboard on tap: the IME overlays the floating bubble
            // window instead of resizing it like in full-screen, so showing it
            // unconditionally would hide the prompt and the extra keys strip.
            if (KeyboardUtils.areDisableSoftKeyboardFlagsSet(BubbleTerminalActivity.this))
                KeyboardUtils.hideSoftKeyboard(BubbleTerminalActivity.this, mTerminalView);
            else
                KeyboardUtils.toggleSoftKeyboard(BubbleTerminalActivity.this);
        }

        @Override
        public boolean shouldBackButtonBeMappedToEscape() {
            return false;
        }

        @Override
        public boolean shouldEnforceCharBasedInput() {
            return false;
        }

        @Override
        public boolean shouldUseCtrlSpaceWorkaround() {
            return false;
        }

        @Override
        public boolean isTerminalViewSelected() {
            return true;
        }

        @Override
        public void copyModeChanged(boolean copyMode) {
        }

        @Override
        public boolean onKeyDown(int keyCode, KeyEvent e, TerminalSession session) {
            if (keyCode == KeyEvent.KEYCODE_ENTER && session != null && !session.isRunning()) {
                finish();
                return true;
            }
            return false;
        }

        @Override
        public boolean onKeyUp(int keyCode, KeyEvent e) {
            return false;
        }

        @Override
        public boolean onLongPress(MotionEvent event) {
            return false;
        }

        @Override
        public boolean readControlKey() {
            return false;
        }

        @Override
        public boolean readAltKey() {
            return false;
        }

        @Override
        public boolean readShiftKey() {
            return false;
        }

        @Override
        public boolean readFnKey() {
            return false;
        }

        @Override
        public boolean onCodePoint(int codePoint, boolean ctrlDown, TerminalSession session) {
            return false;
        }

        @Override
        public void onEmulatorSet() {
            updateBackgroundColor();
        }

        @Override
        public void logError(String tag, String message) {
            Logger.logError(tag, message);
        }

        @Override
        public void logWarn(String tag, String message) {
            Logger.logWarn(tag, message);
        }

        @Override
        public void logInfo(String tag, String message) {
            Logger.logInfo(tag, message);
        }

        @Override
        public void logDebug(String tag, String message) {
            Logger.logDebug(tag, message);
        }

        @Override
        public void logVerbose(String tag, String message) {
            Logger.logVerbose(tag, message);
        }

        @Override
        public void logStackTraceWithMessage(String tag, String message, Exception e) {
            Logger.logStackTraceWithMessage(tag, message, e);
        }

        @Override
        public void logStackTrace(String tag, Exception e) {
            Logger.logStackTrace(tag, e);
        }

    }

}
