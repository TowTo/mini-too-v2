package ai.yunbuilds.minitoo.printer;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * 拿到通知使用权后，除了能读媒体会话，还能读通知本身。
 * 有些音乐 App 的媒体会话拿不到（或系统限制），但通知里一定有歌名，
 * 这里抓一份快照当备用数据源。
 */
public final class MediaListenerService extends NotificationListenerService {

    static volatile String title = "";
    static volatile String text = "";
    static volatile String pkg = "";
    static volatile long stamp = 0L;
    static volatile boolean connected = false;

    @Override
    public void onListenerConnected() {
        connected = true;
        try {
            StatusBarNotification[] current = getActiveNotifications();
            if (current != null) {
                for (StatusBarNotification notification : current) {
                    capture(notification);
                }
            }
        } catch (Exception ignored) {
            // 系统不给就算了
        }
    }

    @Override
    public void onListenerDisconnected() {
        connected = false;
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        capture(sbn);
    }

    private static void capture(StatusBarNotification sbn) {
        try {
            if (sbn == null) {
                return;
            }
            Notification notification = sbn.getNotification();
            if (notification == null) {
                return;
            }
            Bundle extras = notification.extras;
            if (extras == null) {
                return;
            }
            boolean media = "transport".equals(notification.category)
                    || extras.containsKey("android.mediaSession");
            if (!media) {
                return;
            }
            CharSequence t = extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence x = extras.getCharSequence(Notification.EXTRA_TEXT);
            if (t == null) {
                return;
            }
            title = t.toString();
            text = x == null ? "" : x.toString();
            pkg = sbn.getPackageName();
            stamp = System.currentTimeMillis();
        } catch (Exception ignored) {
            // 解析失败就跳过这条通知
        }
    }
}
