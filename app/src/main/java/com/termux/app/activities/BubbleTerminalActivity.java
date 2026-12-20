package com.termux.app.activities;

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
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.termux.R;
import com.termux.app.TermuxActivity;
import com.termux.app.TermuxService;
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
    private TermuxService mTermuxService;
    private TerminalSession mCurrentSession;
    private String mLastHeaderText;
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

        mTitleView = findViewById(R.id.bubble_terminal_title);
        mTerminalView = findViewById(R.id.bubble_terminal_view);
        mTerminalView.setTerminalViewClient(new BubbleTerminalViewClient());

        findViewById(R.id.bubble_terminal_close_button).setOnClickListener(v -> finish());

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
        if (mTerminalView != null)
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
            KeyboardUtils.showSoftKeyboard(BubbleTerminalActivity.this, mTerminalView);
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
