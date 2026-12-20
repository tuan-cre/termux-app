package com.termux.app.terminal;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.Person;
import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.drawable.IconCompat;

import com.termux.R;
import com.termux.app.BubbleTerminalActivity;
import com.termux.shared.logger.Logger;

import java.util.Collections;

/**
 * Posts the bubble notification that expands into {@link BubbleTerminalActivity}.
 */
public final class TermuxBubbleNotification {

    private static final String LOG_TAG = "TermuxBubbleNotification";

    private static final String BUBBLE_CHANNEL_ID = "termux_terminal_bubble";
    private static final String BUBBLE_SHORTCUT_ID = "termux_bubble_terminal";
    private static final int BUBBLE_NOTIFICATION_ID = 4242;

    private TermuxBubbleNotification() {
    }

    public static void showBubbleNotification(Context context) {
        try {
            setupNotificationChannel(context);
            publishBubbleShortcut(context);

            Intent bubbleIntent = new Intent(context, BubbleTerminalActivity.class);
            PendingIntent bubblePendingIntent = PendingIntent.getActivity(context, 0, bubbleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            IconCompat bubbleIcon = IconCompat.createWithResource(context, R.mipmap.ic_launcher);

            NotificationCompat.BubbleMetadata bubbleMetadata = new NotificationCompat.BubbleMetadata.Builder(
                bubblePendingIntent, bubbleIcon)
                .setDesiredHeight(400)
                .build();

            Person termuxPerson = new Person.Builder()
                .setName("Termux")
                .setImportant(true)
                .build();

            NotificationCompat.MessagingStyle messagingStyle = new NotificationCompat.MessagingStyle(termuxPerson)
                .setConversationTitle("Termux")
                .addMessage(context.getString(R.string.bubble_notification_text),
                    System.currentTimeMillis(), termuxPerson);

            NotificationCompat.Builder builder = new NotificationCompat.Builder(context, BUBBLE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_service_notification)
                .setColor(0xFF607D8B)
                .setContentTitle("Termux")
                .setContentText(context.getString(R.string.bubble_notification_text))
                // If bubbles are disabled for the app, tapping the notification
                // still opens the terminal activity as a normal activity
                .setContentIntent(bubblePendingIntent)
                .setBubbleMetadata(bubbleMetadata)
                .setShortcutId(BUBBLE_SHORTCUT_ID)
                .setStyle(messagingStyle)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setOnlyAlertOnce(true);

            NotificationManagerCompat.from(context).notify(BUBBLE_NOTIFICATION_ID, builder.build());
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Failed to show terminal bubble notification", e);
            Logger.showToast(context, "Failed to show terminal bubble. Make sure notifications and bubbles are allowed for Termux in Android Settings.", true);
        }
    }

    private static void publishBubbleShortcut(Context context) {
        try {
            ShortcutInfoCompat shortcut = new ShortcutInfoCompat.Builder(context, BUBBLE_SHORTCUT_ID)
                .setShortLabel("Termux")
                .setLongLabel("Termux terminal")
                .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                .setCategories(Collections.singleton(
                    com.termux.shared.termux.TermuxConstants.TERMUX_PACKAGE_NAME + ".category.BUBBLE_TERMINAL"))
                .setIntent(new Intent(Intent.ACTION_DEFAULT))
                .setLongLived(true)
                .build();
            ShortcutManagerCompat.pushDynamicShortcut(context, shortcut);
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Failed to publish bubble shortcut", e);
        }
    }

    private static void setupNotificationChannel(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;

        NotificationManager notificationManager =
            (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (notificationManager == null) return;
        if (notificationManager.getNotificationChannel(BUBBLE_CHANNEL_ID) != null) return;

        NotificationChannel channel = new NotificationChannel(BUBBLE_CHANNEL_ID,
            context.getString(R.string.bubble_notification_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT);
        channel.setDescription(context.getString(R.string.bubble_notification_text));
        notificationManager.createNotificationChannel(channel);
    }

}
