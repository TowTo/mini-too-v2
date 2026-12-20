package ai.yunbuilds.minitoo.printer;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Locale;

/** 从 Klipper 的 Moonraker 读打印进度，只读，不发送任何控制指令。 */
final class Printer {

    private static final String QUERY =
            "print_stats&display_status&extruder&heater_bed&gcode_move&fan";

    static final class Reading {
        String state = "standby";
        String file = "";
        float progress = 0f;
        float nozzle = -1f;
        float nozzleTarget = -1f;
        float bed = -1f;
        float bedTarget = -1f;
        long remain = -1L;
        String eta = "";
        /** 当前喷嘴高度，来自 gcode 坐标系的 Z。 */
        float z = -1f;
        /** 切片文件报告的层，未配置层信息时为 -1。 */
        int layer = -1;
        int layers = -1;
        /** 已消耗耗材长度，单位毫米。 */
        float filament = -1f;
        /** 模型冷却风扇，0~1。 */
        float fan = -1f;
        /** 喷嘴加热功率，0~1。 */
        float nozzlePower = -1f;
        /** 已打印时长（秒），来自 print_stats.print_duration。 */
        long elapsed = -1L;
        /** 切片预估总时长（秒），来自 Moonraker 的 metadata，拿不到为 -1。 */
        long estimateTotal = -1L;
        /** 开始打印的时刻（毫秒），拿不到为 -1。 */
        long startMillis = -1L;
    }

    private Printer() {
    }

    static Reading fetch(String baseUrl) throws Exception {
        if (baseUrl == null || baseUrl.isEmpty()) {
            throw new Exception("未配置打印机地址");
        }
        String url = baseUrl.replaceAll("/+$", "") + "/printer/objects/query?" + QUERY;
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(4000);
        connection.setReadTimeout(6000);
        connection.setRequestProperty("Accept", "application/json");
        connection.setUseCaches(false);
        try {
            int code = connection.getResponseCode();
            if (code != 200) {
                throw new Exception("Moonraker HTTP " + code);
            }
            String text = readAll(connection.getInputStream());
            JSONObject payload = new JSONObject(text);
            JSONObject result = payload.optJSONObject("result");
            if (result == null) {
                throw new Exception("Moonraker 返回格式不支持");
            }
            JSONObject status = result.optJSONObject("status");
            if (status == null) {
                throw new Exception("Moonraker 未返回 status");
            }
            return parse(status);
        } finally {
            connection.disconnect();
        }
    }

    private static Reading parse(JSONObject status) {
        Reading reading = new Reading();
        JSONObject stats = status.optJSONObject("print_stats");
        JSONObject display = status.optJSONObject("display_status");
        if (stats != null) {
            String state = stats.optString("state", "standby");
            reading.state = state.isEmpty() ? "standby" : state;
            reading.file = stats.optString("filename", "");
            double filament = stats.optDouble("filament_used", Double.NaN);
            if (!Double.isNaN(filament) && filament >= 0d) {
                reading.filament = (float) filament;
            }
            JSONObject info = stats.optJSONObject("info");
            if (info != null) {
                reading.layer = info.optInt("current_layer", -1);
                reading.layers = info.optInt("total_layer", -1);
            }
        }
        if (display != null) {
            double progress = display.optDouble("progress", 0d);
            if (Double.isNaN(progress) || progress < 0d) {
                progress = 0d;
            }
            if (progress > 1d) {
                progress = 1d;
            }
            reading.progress = (float) progress;
        }
        JSONObject move = status.optJSONObject("gcode_move");
        if (move != null) {
            JSONArray position = move.optJSONArray("gcode_position");
            if (position != null && position.length() >= 3) {
                double z = position.optDouble(2, Double.NaN);
                if (!Double.isNaN(z)) {
                    reading.z = (float) z;
                }
            }
        }
        JSONObject fan = status.optJSONObject("fan");
        if (fan != null) {
            double speed = fan.optDouble("speed", Double.NaN);
            if (!Double.isNaN(speed)) {
                reading.fan = (float) Math.max(0d, Math.min(1d, speed));
            }
        }
        heater(status.optJSONObject("extruder"), reading, true);
        heater(status.optJSONObject("heater_bed"), reading, false);
        if (stats != null) {
            double used = stats.optDouble("print_duration", Double.NaN);
            if (!Double.isNaN(used) && used >= 0d) {
                reading.elapsed = (long) used;
                reading.startMillis = System.currentTimeMillis() - (long) (used * 1000d);
            }
        }
        if ("printing".equals(reading.state)) {
            double duration = stats == null ? 0d : stats.optDouble("print_duration", 0d);
            if (Double.isNaN(duration) || duration < 0d) {
                duration = 0d;
            }
            JSONObject info = stats == null ? null : stats.optJSONObject("info");
            double total = info == null ? 0d : info.optDouble("total_duration", 0d);
            double remain = -1d;
            if (!Double.isNaN(total) && total > duration) {
                remain = total - duration;
            } else if (reading.progress > 0.01f) {
                remain = duration * (1d - reading.progress) / reading.progress;
            }
            if (remain >= 0d) {
                reading.remain = (long) remain;
                long finish = System.currentTimeMillis() + (long) (remain * 1000d);
                reading.eta = new java.text.SimpleDateFormat("HH:mm", Locale.US)
                        .format(new java.util.Date(finish));
            }
        }
        return reading;
    }

    private static void heater(JSONObject heater, Reading reading, boolean nozzle) {
        if (heater == null) {
            return;
        }
        double actual = heater.optDouble("temperature", Double.NaN);
        double target = heater.optDouble("target", Double.NaN);
        double power = heater.optDouble("power", Double.NaN);
        if (nozzle) {
            reading.nozzle = Double.isNaN(actual) ? -1f : (float) actual;
            reading.nozzleTarget = Double.isNaN(target) ? -1f : (float) target;
            reading.nozzlePower = Double.isNaN(power) ? -1f : (float) power;
        } else {
            reading.bed = Double.isNaN(actual) ? -1f : (float) actual;
            reading.bedTarget = Double.isNaN(target) ? -1f : (float) target;
        }
    }

    private static String estimateFile = "";
    private static long estimateValue = -1L;
    private static long estimateAt;

    /**
     * 切片预估总时长（秒），来自 Moonraker 的 /server/files/metadata?filename=...
     * 同一个文件十分钟内只问一次；拿不到返回 -1。
     */
    static long estimateSeconds(String baseUrl, String file) {
        if (baseUrl == null || baseUrl.isEmpty() || file == null || file.isEmpty()) {
            return -1L;
        }
        synchronized (Printer.class) {
            if (file.equals(estimateFile) && System.currentTimeMillis() - estimateAt < 600000L) {
                return estimateValue;
            }
        }
        long value = -1L;
        try {
            String url = baseUrl.replaceAll("/+$", "") + "/server/files/metadata?filename="
                    + URLEncoder.encode(file, "UTF-8").replace("+", "%20");
            HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(4000);
            connection.setReadTimeout(6000);
            connection.setUseCaches(false);
            try {
                if (connection.getResponseCode() == 200) {
                    JSONObject payload = new JSONObject(readAll(connection.getInputStream()));
                    JSONObject result = payload.optJSONObject("result");
                    double est = result == null ? Double.NaN
                            : result.optDouble("estimated_time", Double.NaN);
                    if (!Double.isNaN(est) && est > 0d) {
                        value = (long) est;
                    }
                }
            } finally {
                connection.disconnect();
            }
        } catch (Exception ignored) {
            // 拿不到就显示 —
        }
        synchronized (Printer.class) {
            estimateFile = file;
            estimateValue = value;
            estimateAt = System.currentTimeMillis();
        }
        return value;
    }

    /**
     * 取切片时内嵌的 32×32 预览图。Moonraker 把它放在 gcodes/.thumbs/ 下，
     * 文件名沿用切片名，只把扩展名换成 -32x32.png。
     */
    static Bitmap thumbnail(String baseUrl, String file) {
        if (baseUrl == null || baseUrl.isEmpty() || file == null || file.isEmpty()) {
            return null;
        }
        String name = file;
        int cut = name.lastIndexOf('/');
        if (cut >= 0) {
            name = name.substring(cut + 1);
        }
        if (name.endsWith(".gcode")) {
            name = name.substring(0, name.length() - 6);
        }
        // 切片里通常同时内嵌 32 和 300 两种尺寸，取大图再缩，细节比小图放大强得多
        Bitmap best = null;
        for (String variant : new String[]{"-300x300.png", "-32x32.png"}) {
            byte[] png = download(baseUrl, name + variant);
            if (png == null) {
                continue;
            }
            Bitmap decoded = BitmapFactory.decodeByteArray(png, 0, png.length);
            if (decoded == null) {
                continue;
            }
            best = decoded;
            if (decoded.getWidth() >= THUMB_PIXELS) {
                break;
            }
        }
        if (best == null) {
            return null;
        }
        return shrink(best, THUMB_PIXELS);
    }

    /** 缩略图上屏边长，屏幕上一比一贴，不再二次缩放。 */
    static final int THUMB_PIXELS = 72;

    /**
     * 切片缩略图是半透明灰阶渲染，直接贴上去在深底上又暗又糊。
     * 这里把亮度拉成满对比的青色，背景压成页面底色，形状才立得起来。
     */
    @SuppressWarnings("unused")
    private static Bitmap stylize(Bitmap source) {
        int width = source.getWidth();
        int height = source.getHeight();
        int count = width * height;
        int[] pixels = new int[count];
        source.getPixels(pixels, 0, width, 0, 0, width, height);
        for (int index = 0; index < count; index++) {
            int color = pixels[index];
            int alpha = (color >>> 24) & 0xFF;
            if (alpha < 48) {
                pixels[index] = 0xFF0B1424;
                continue;
            }
            int r = (color >> 16) & 0xFF;
            int g = (color >> 8) & 0xFF;
            int b = color & 0xFF;
            int luma = (r * 299 + g * 587 + b * 114) / 1000;
            float ratio = Math.max(0f, Math.min(1f, (luma - 85) / 115f));
            ratio = (float) Math.pow(ratio, 0.7f);
            int outR = (int) (0x1E + (0xD6 - 0x1E) * ratio);
            int outG = (int) (0x3C + (0xF6 - 0x3C) * ratio);
            int outB = (int) (0x4C + (0xFF - 0x4C) * ratio);
            pixels[index] = 0xFF000000 | (outR << 16) | (outG << 8) | outB;
        }
        Bitmap out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        out.setPixels(pixels, 0, width, 0, 0, width, height);
        return out;
    }

    /** 逐级减半再收尾，避免一步大比例缩放丢掉细线。 */
    private static Bitmap shrink(Bitmap source, int target) {
        Bitmap current = source;
        while (current.getWidth() / 2 >= target) {
            Bitmap next = Bitmap.createScaledBitmap(current, current.getWidth() / 2,
                    current.getHeight() / 2, true);
            if (next == current) {
                break;
            }
            current = next;
        }
        if (current.getWidth() != target) {
            current = Bitmap.createScaledBitmap(current, target, target, true);
        }
        return current;
    }

    private static byte[] download(String baseUrl, String fileName) {
        try {
            // 只编码文件名，路径分隔符必须保留，否则服务端会当成一个字面量文件名
            String encoded = URLEncoder.encode(fileName, "UTF-8").replace("+", "%20");
            String url = baseUrl.replaceAll("/+$", "") + "/server/files/gcodes/.thumbs/" + encoded;
            HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(4000);
            connection.setReadTimeout(6000);
            connection.setUseCaches(false);
            try {
                if (connection.getResponseCode() != 200) {
                    return null;
                }
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                InputStream stream = connection.getInputStream();
                byte[] chunk = new byte[8192];
                int count;
                while ((count = stream.read(chunk)) > 0) {
                    buffer.write(chunk, 0, count);
                    if (buffer.size() > 524288) {
                        return null;
                    }
                }
                return buffer.toByteArray();
            } finally {
                connection.disconnect();
            }
        } catch (Exception error) {
            return null;
        }
    }

    private static String readAll(InputStream stream) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int count;
        while ((count = stream.read(chunk)) > 0) {
            buffer.write(chunk, 0, count);
            if (buffer.size() > 262144) {
                throw new Exception("Moonraker 响应过大");
            }
        }
        return buffer.toString("UTF-8");
    }
}
