package ai.yunbuilds.minitoo.printer;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 把运行过程写进一个文本文件。
 * 位置在应用的外部专属目录，不需要存储权限，也能被端侧工具直接读到。
 */
final class Logs {

    private static final long MAX_BYTES = 256L * 1024L;
    private static Context app;
    private static File target;

    private Logs() {
    }

    static synchronized void attach(Context context) {
        if (context == null) {
            return;
        }
        app = context.getApplicationContext();
        target = null;
    }

    static synchronized File file() {
        if (target == null && app != null) {
            File dir = app.getExternalFilesDir(null);
            if (dir == null) {
                dir = app.getFilesDir();
            }
            if (dir != null) {
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                target = new File(dir, "minitoo.log");
            }
        }
        return target;
    }

    static synchronized void write(String line) {
        File out = file();
        if (out == null) {
            return;
        }
        try {
            if (out.length() > MAX_BYTES) {
                File older = new File(out.getParentFile(), "minitoo.old.log");
                if (older.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    older.delete();
                }
                //noinspection ResultOfMethodCallIgnored
                out.renameTo(older);
            }
            String stamp = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
            FileOutputStream stream = new FileOutputStream(out, true);
            try {
                stream.write((stamp + "  " + line + "\n").getBytes("UTF-8"));
            } finally {
                stream.close();
            }
        } catch (IOException ignored) {
            // 日志写不进去不影响投屏
        }
    }

    static synchronized void clear() {
        File out = file();
        if (out != null && out.exists()) {
            //noinspection ResultOfMethodCallIgnored
            out.delete();
        }
    }

    /** 把当前日志整体读出来，供导出用。 */
    static synchronized String dump() {
        File out = file();
        if (out == null || !out.exists()) {
            return "（还没有日志）";
        }
        try {
            java.io.FileInputStream stream = new java.io.FileInputStream(out);
            try {
                byte[] buffer = new byte[(int) out.length()];
                int read = 0;
                while (read < buffer.length) {
                    int step = stream.read(buffer, read, buffer.length - read);
                    if (step <= 0) {
                        break;
                    }
                    read += step;
                }
                return new String(buffer, 0, read, "UTF-8");
            } finally {
                stream.close();
            }
        } catch (IOException error) {
            return "（读取失败：" + error.getMessage() + "）";
        }
    }

    /**
     * 把日志写到公开的下载目录，云侧工具才读得到。
     * 应用专属目录受 Android 11 起的访问限制，外部读不了，所以必须落到 Download。
     */
    static synchronized boolean export(Context context) {
        if (context == null) {
            return false;
        }
        try {
            byte[] content = dump().getBytes("UTF-8");
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, "minitoo-log.txt");
                values.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
                values.put(MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/MiniTooPrintScreen");
                try {
                    context.getContentResolver().delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            MediaStore.Downloads.DISPLAY_NAME + "=?",
                            new String[]{"minitoo-log.txt"});
                } catch (Exception ignored) {
                    // 没有旧文件就算了
                }
                Uri target = context.getContentResolver()
                        .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (target == null) {
                    return false;
                }
                OutputStream stream = context.getContentResolver().openOutputStream(target);
                if (stream == null) {
                    return false;
                }
                try {
                    stream.write(content);
                } finally {
                    stream.close();
                }
                return true;
            }
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "MiniTooPrintScreen");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            FileOutputStream stream = new FileOutputStream(new File(dir, "minitoo-log.txt"));
            try {
                stream.write(content);
            } finally {
                stream.close();
            }
            return true;
        } catch (Exception error) {
            return false;
        }
    }

    static String path() {
        File out = file();
        return out == null ? "不可用" : out.getAbsolutePath();
    }
}
