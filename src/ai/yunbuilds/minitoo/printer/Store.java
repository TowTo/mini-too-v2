package ai.yunbuilds.minitoo.printer;

import android.content.Context;
import android.content.SharedPreferences;

/** 配置只落在本机，不联网同步。 */
final class Store {

    private static final String DEFAULT_PRINTER = "http://192.168.68.115:7125";

    private final SharedPreferences sp;

    Store(Context context) {
        sp = context.getApplicationContext().getSharedPreferences("minitoo", Context.MODE_PRIVATE);
    }

    String printerUrl() {
        String value = sp.getString("printer_url", DEFAULT_PRINTER);
        if (value == null || value.trim().isEmpty()) {
            return DEFAULT_PRINTER;
        }
        return value.trim();
    }

    void printerUrl(String value) {
        sp.edit().putString("printer_url", value == null ? "" : value.trim()).apply();
    }

    String mac() {
        String value = sp.getString("mac", "");
        return value == null ? "" : value;
    }

    void mac(String value) {
        sp.edit().putString("mac", value == null ? "" : value).apply();
    }

    boolean simulate() {
        return sp.getBoolean("simulate", false);
    }

    void simulate(boolean value) {
        sp.edit().putBoolean("simulate", value).apply();
    }

    /** 通知使用权是否自动跳转过一次。 */
    boolean askedListener() {
        return sp.getBoolean("asked_listener", false);
    }

    void askedListener(boolean value) {
        sp.edit().putBoolean("asked_listener", value).apply();
    }

    /** 界面主题 0~3。 */
    int theme() {
        return Math.max(0, Math.min(3, sp.getInt("theme", 0)));
    }

    void theme(int value) {
        sp.edit().putInt("theme", Math.max(0, Math.min(3, value))).apply();
    }

    /** 打印机页风格 1~4。 */
    int style() {
        return Math.max(1, Math.min(4, sp.getInt("style", 1)));
    }

    void style(int value) {
        sp.edit().putInt("style", Math.max(1, Math.min(4, value))).apply();
    }

    /** 单帧 JPEG 字节预算，默认 4350；调大能提画质，但要看设备吃不吃得下。 */
    int jpegBudget() {
        return Math.max(3000, Math.min(20000, sp.getInt("budget", 4350)));
    }

    void jpegBudget(int value) {
        sp.edit().putInt("budget", Math.max(3000, Math.min(20000, value))).apply();
    }

    int refresh() {
        return Math.max(5, Math.min(600, sp.getInt("refresh", 10)));
    }

    void refresh(int value) {
        sp.edit().putInt("refresh", Math.max(5, Math.min(600, value))).apply();
    }
}
