package ai.yunbuilds.minitoo.printer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/** 天气：open-meteo 免费接口，无需 Key，10 分钟缓存。 */
final class Weather {

    private static final long TTL = 10 * 60 * 1000L;

    static final class Data {
        float temperature;
        float high;
        float low;
        float humidity;
        float wind;
        int code;
        String text = "";
        String place = "";
        long observed;
    }

    private static volatile Data cache;

    private Weather() {
    }

    static Data cached() {
        return cache;
    }

    static boolean stale() {
        Data current = cache;
        return current == null || System.currentTimeMillis() - current.observed > TTL;
    }

    /** 阻塞调用，务必在后台线程执行。 */
    static Data fetch(double latitude, double longitude, String place) throws Exception {
        String url = String.format(Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                        + "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m"
                        + "&daily=temperature_2m_max,temperature_2m_min"
                        + "&timezone=auto&forecast_days=1",
                latitude, longitude);
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(6000);
        connection.setReadTimeout(8000);
        connection.setRequestProperty("Accept", "application/json");
        connection.setUseCaches(false);
        try {
            int status = connection.getResponseCode();
            if (status != 200) {
                throw new Exception("天气 HTTP " + status);
            }
            String body = readAll(connection.getInputStream());
            JSONObject payload = new JSONObject(body);
            JSONObject current = payload.optJSONObject("current");
            if (current == null) {
                throw new Exception("天气返回缺少 current");
            }
            Data data = new Data();
            data.temperature = (float) current.optDouble("temperature_2m", 0d);
            data.humidity = (float) current.optDouble("relative_humidity_2m", 0d);
            data.wind = (float) current.optDouble("wind_speed_10m", 0d);
            data.code = current.optInt("weather_code", -1);
            data.text = describe(data.code);
            data.place = place == null ? "" : place;
            JSONObject daily = payload.optJSONObject("daily");
            if (daily != null) {
                JSONArray high = daily.optJSONArray("temperature_2m_max");
                JSONArray low = daily.optJSONArray("temperature_2m_min");
                if (high != null && high.length() > 0) {
                    data.high = (float) high.optDouble(0, 0d);
                }
                if (low != null && low.length() > 0) {
                    data.low = (float) low.optDouble(0, 0d);
                }
            }
            data.observed = System.currentTimeMillis();
            cache = data;
            return data;
        } finally {
            connection.disconnect();
        }
    }

    /** WMO 天气代码转中文。 */
    private static String describe(int code) {
        switch (code) {
            case 0:
                return "晴";
            case 1:
                return "晴间多云";
            case 2:
                return "多云";
            case 3:
                return "阴";
            case 45:
            case 48:
                return "有雾";
            case 51:
                return "小毛雨";
            case 53:
                return "毛毛雨";
            case 55:
                return "浓毛雨";
            case 56:
            case 57:
                return "冻毛雨";
            case 61:
                return "小雨";
            case 63:
                return "中雨";
            case 65:
                return "大雨";
            case 66:
            case 67:
                return "冻雨";
            case 71:
                return "小雪";
            case 73:
                return "中雪";
            case 75:
                return "大雪";
            case 77:
                return "米雪";
            case 80:
                return "阵雨";
            case 81:
                return "强阵雨";
            case 82:
                return "暴雨";
            case 85:
            case 86:
                return "阵雪";
            case 95:
                return "雷阵雨";
            case 96:
            case 99:
                return "雷暴冰雹";
            default:
                return "未知";
        }
    }

    private static String readAll(InputStream stream) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int count;
        while ((count = stream.read(chunk)) > 0) {
            buffer.write(chunk, 0, count);
            if (buffer.size() > 131072) {
                throw new Exception("天气响应过大");
            }
        }
        return buffer.toString("UTF-8");
    }
}
