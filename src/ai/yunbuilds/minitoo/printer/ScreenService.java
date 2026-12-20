package ai.yunbuilds.minitoo.printer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.StatFs;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 前台服务负责唯一的蓝牙 socket 与轮询循环：按当前页面渲染、内容变了才推屏。
 * 打印机取数失败只影响打印机页，不会阻塞其它页面。
 */
public class ScreenService extends Service {

    static final String ACTION_STOP = "ai.yunbuilds.minitoo.printer.STOP";

    /** 当前显示页，由界面标签切换。 */
    private static final AtomicInteger PAGE = new AtomicInteger(Screen.PAGE_PRINTER);

    static void setPage(int value) {
        PAGE.set(value);
    }

    static int page() {
        return PAGE.get();
    }

    /** 一次上屏的采样，界面画波形用。 */
    static final class Sample {
        final long at;
        final int bytes;
        final int chunks;
        final int millis;
        final int quality;

        Sample(long at, int bytes, int chunks, int millis, int quality) {
            this.at = at;
            this.bytes = bytes;
            this.chunks = chunks;
            this.millis = millis;
            this.quality = quality;
        }
    }

    /** 近 5 分钟的上屏记录，只留窗口内的，最多几百条。 */
    private static final long HISTORY_WINDOW = 5L * 60L * 1000L;
    private static final java.util.ArrayList<Sample> HISTORY = new java.util.ArrayList<>();

    static synchronized void record(Sample sample) {
        HISTORY.add(sample);
        long floor = sample.at - HISTORY_WINDOW;
        int drop = 0;
        while (drop < HISTORY.size() && HISTORY.get(drop).at < floor) {
            drop++;
        }
        if (drop > 0) {
            HISTORY.subList(0, drop).clear();
        }
    }

    static synchronized java.util.List<Sample> history() {
        return new java.util.ArrayList<>(HISTORY);
    }

    /** 界面定位到的坐标，天气拉取用；没有就跳过。 */
    static volatile double[] location;

    static final State state = new State();

    static final class State {
        volatile String status = "未启动";
        volatile String error = "";
        volatile String printer = "未查询";
        volatile String bluetooth = "未连接";
        volatile String transfer = "—";
        volatile Printer.Reading reading;
        volatile long latency;
        volatile Bitmap bitmap;
        /** 设备真正显示的那一帧（JPEG 解码回来），预览用它才所见即所得。 */
        volatile Bitmap shown;
        volatile int posted;
        volatile long postedAt;
        volatile boolean running;
    }

    private static final String CHANNEL = "screen";
    /** 打印机页只比较上半部分，避免时间字段单独跳变导致刷屏。 */
    private static final int PRINTER_SIGNATURE_HEIGHT = 118;
    private static final int CARD_SIGNATURE_HEIGHT = 118;

    private volatile boolean running;
    private Thread worker;
    private Link link;
    private int lastSignature;
    private int lastPage = -1;
    private boolean weatherBusy;
    /** 上一次取数是否失败，用来判断打印机是否离线。 */
    private volatile boolean printerOffline = true;
    /** 模型缩略图缓存，按文件名换。 */
    /** 模型缩略图，界面卡片预览也要用，所以放静态。 */
    private static volatile Bitmap thumb;
    private static final Object THUMB_LOCK = new Object();

    static Bitmap modelThumbnail() {
        synchronized (THUMB_LOCK) {
            return thumb;
        }
    }
    private String thumbFile = "";
    private long thumbAt;
    private static final long THUMB_TTL = 30L * 60L * 1000L;
    private volatile String baseUrl = "";
    private long simStart;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Logs.attach(this);
        Screen.attach(this);
        String action = intent == null ? "null" : String.valueOf(intent.getAction());
        Logs.write("service 启动 action=" + action);
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            Logs.write("service 收到停止指令");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!startForegroundCompat()) {
            return START_NOT_STICKY;
        }
        if (!running) {
            running = true;
            state.running = true;
            state.error = "";
            state.status = "启动中";
            worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    loop();
                }
            }, "minitoo-screen");
            worker.start();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        Logs.write("service 销毁");
        running = false;
        state.running = false;
        state.status = "已停止";
        state.bluetooth = "未连接";
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
        closeLink();
        super.onDestroy();
    }

    private void loop() {
        while (running) {
            long started = System.currentTimeMillis();
            Store store = new Store(this);
            baseUrl = store.printerUrl();
            hold(this);
            Link.setBudget(store.jpegBudget());
            Screen.applyTheme(store.theme());
            String mac = store.mac();
            try {
                if (mac.isEmpty()) {
                    throw new IOException("还没选屏幕设备");
                }
                if (link == null || !link.isConnected()) {
                    closeLink();
                    link = new Link(mac);
                    state.status = "连接屏幕…";
                    state.bluetooth = "连接中";
                    link.connect();
                    lastSignature = 0;
                    state.status = "屏幕已连接";
                    state.bluetooth = "已连接";
                    Logs.write("屏幕已连接");
                }
                if (PAGE.get() != lastPage) {
                    lastSignature = 0;
                }

                // 打印机页、模型页、时间页都要用打印机数据（进度/温度/剩余），不能只在打印机页取数
                String fetchError = null;
                if (store.simulate()) {
                    Printer.Reading fake = simulated();
                    state.reading = fake;
                    state.printer = "模拟 · " + fake.state + " · "
                            + Math.round(fake.progress * 100f) + "%";
                } else if (PAGE.get() == Screen.PAGE_WEATHER && printerOffline) {
                    // 停在天气页但打印机之前是离线的：后台试着连，连上就自动切回打印页
                    try {
                        Printer.fetch(store.printerUrl());
                        printerOffline = false;
                        setPage(Screen.PAGE_PRINTER);
                        lastSignature = 0;
                        Logs.write("打印机恢复在线，自动切回打印页");
                    } catch (Exception ignored) {
                        // 还没恢复，下一轮再试
                    }
                } else if (needsReading()) {
                    try {
                        long fetched = System.currentTimeMillis();
                        Printer.Reading reading = Printer.fetch(store.printerUrl());
                        state.latency = System.currentTimeMillis() - fetched;
                        reading.estimateTotal = Printer.estimateSeconds(store.printerUrl(), reading.file);
                        state.reading = reading;
                        printerOffline = false;
                        state.printer = "在线 · " + reading.state + " · "
                                + Math.round(reading.progress * 100f) + "%";
                        Logs.write("打印机 " + reading.state + " "
                                + Math.round(reading.progress * 100f) + "%");
                    } catch (Exception error) {
                        fetchError = message(error);
                        printerOffline = true;
                        state.printer = state.reading != null
                                ? "离线 · 显示上一帧" : "离线";
                        Logs.write("打印机取数失败：" + fetchError);
                    }
                }

                // 滚动时用更小的一帧，少几块数据，屏上的字跟手一些
                boolean scrolling = PAGE.get() == Screen.PAGE_WEATHER && Screen.weatherScrolls();
                Link.setBudget(scrolling ? Math.min(store.jpegBudget(), 3200) : store.jpegBudget());
                Bitmap bitmap = render(fetchError);
                int signature = signatureFor(bitmap);
                state.bitmap = bitmap;
                if (signature != lastSignature) {
                    Link.Transfer transfer = link.upload(bitmap);
                    lastSignature = signature;
                    state.posted++;
                    state.postedAt = System.currentTimeMillis();
                    record(new Sample(state.postedAt, transfer.bytes, transfer.chunks,
                            transfer.millis, transfer.quality));
                    state.transfer = transfer.chunks + " 块 / " + transfer.millis + "ms / 画质 "
                            + transfer.quality;
                    if (transfer.shown != null) {
                        state.shown = transfer.shown;
                    }
                    state.status = "已上屏 " + stamp();
                } else {
                    state.status = "屏幕已是当前画面";
                }
                state.error = fetchError == null ? "" : fetchError;
                lastPage = PAGE.get();
                refreshNotification();
            } catch (Exception error) {
                Logs.write("循环异常：" + message(error));
                state.error = message(error);
                state.status = "重试中";
                state.bluetooth = "未连接";
                closeLink();
                lastSignature = 0;
            }
            long wait = pollSeconds(store) * 1000L;
            if (PAGE.get() == Screen.PAGE_WEATHER && Screen.weatherScrolls()) {
                wait = 90L;   // 滚动需要更密的刷新
            }
            idleMs(wait);
        }
    }

    /** 90 秒走完一轮，停 10 秒后重来，方便反复看进度条和温度变化。 */
    private Printer.Reading simulated() {
        final long cycle = 90000L;
        if (simStart == 0L || System.currentTimeMillis() - simStart > cycle + 10000L) {
            simStart = System.currentTimeMillis();
        }
        long elapsed = Math.min(cycle, System.currentTimeMillis() - simStart);
        float ratio = elapsed / (float) cycle;

        Printer.Reading reading = new Printer.Reading();
        reading.state = ratio >= 1f ? "complete" : "printing";
        reading.progress = ratio;
        reading.file = "模拟_花瓶_0.2mm_PLA.gcode";
        reading.z = 0.2f + ratio * 79.8f;
        reading.layer = (int) (ratio * 400);
        reading.layers = 400;
        reading.filament = ratio * 2400f;
        reading.nozzleTarget = 215f;
        reading.bedTarget = 60f;
        reading.nozzle = Math.min(215f, 28f + ratio * 1400f);
        reading.bed = Math.min(60f, 26f + ratio * 500f);
        reading.remain = ratio >= 1f ? -1L : (long) ((1f - ratio) * cycle / 1000f);
        reading.elapsed = (long) (elapsed / 1000f);
        reading.estimateTotal = cycle / 1000L;
        if (reading.remain > 0) {
            reading.eta = new SimpleDateFormat("HH:mm", Locale.US)
                    .format(new Date(System.currentTimeMillis() + reading.remain * 1000L));
        }
        return reading;
    }

    /** 打印机页正在取数失败，且从未拿到过数据，就算离线。 */
    private boolean offline(String fetchError) {
        if (fetchError == null || fetchError.isEmpty()) {
            return false;
        }
        return state.reading == null || state.printer.startsWith("离线");
    }

    private Bitmap render(String fetchError) {
        switch (PAGE.get()) {
            case Screen.PAGE_PHONE:
                return Screen.phone(phoneState());
            case Screen.PAGE_NETWORK:
                return Screen.network(netState());
            case Screen.PAGE_WEATHER:
                ensureWeather();
                return Screen.weather(Weather.cached(), scrollOffset());
            case Screen.PAGE_CLOCK:
                return Screen.clock(System.currentTimeMillis(), clockNote());
            case Screen.PAGE_MODEL:
                return Screen.model(state.reading, thumbnail(), fetchError);
            case Screen.PAGE_MUSIC:
                return Screen.music(musicState());
            case Screen.PAGE_PROGRESS:
                return Screen.progressPage(state.reading, fetchError);
            default:
                // 打印机没连上就先用天气顶上，连上后自动切回打印页
                if (offline(fetchError)) {
                    ensureWeather();
                    return Screen.weather(Weather.cached(), scrollOffset());
                }
                return Screen.printer(state.reading, fetchError);
        }
    }

    /** 这几页都要打印机数据：打印机页、模型页（进度/风扇/喷嘴功率）、时间页（本单剩余）。 */
    private static boolean needsReading() {
        int page = PAGE.get();
        return page == Screen.PAGE_PRINTER || page == Screen.PAGE_MODEL
                || page == Screen.PAGE_CLOCK || page == Screen.PAGE_PROGRESS;
    }

    private int signatureFor(Bitmap bitmap) {
        switch (PAGE.get()) {
            case Screen.PAGE_NETWORK: {
                // 延迟每轮都在变，不该触发刷屏；只看地址与网段
                Screen.NetState net = netState();
                return (net.ip + "|" + net.subnet + "|" + net.host + "|"
                        + (net.latency > 0)).hashCode();
            }
            case Screen.PAGE_CLOCK:
                return (int) (System.currentTimeMillis() / 60000L);
            case Screen.PAGE_PHONE:
            case Screen.PAGE_WEATHER:
            case Screen.PAGE_MUSIC:
                return Screen.signature(bitmap, CARD_SIGNATURE_HEIGHT);
            default:
                return Screen.signature(bitmap, PRINTER_SIGNATURE_HEIGHT);
        }
    }

    private Screen.PhoneState phoneState() {
        Screen.PhoneState phone = new Screen.PhoneState();
        try {
            BatteryManager manager = (BatteryManager) getSystemService(BATTERY_SERVICE);
            if (manager != null) {
                phone.battery = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                phone.charging = manager.isCharging();
            }
        } catch (Exception ignored) {
            // 部分机型不支持
        }
        try {
            Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery != null) {
                int tenths = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                if (tenths != Integer.MIN_VALUE) {
                    phone.temperature = tenths / 10f;
                }
            }
        } catch (Exception ignored) {
            // 粘性广播查询受限
        }
        try {
            StatFs stat = new StatFs(Environment.getDataDirectory().getPath());
            phone.storage = String.format(Locale.US, "%.1f GB",
                    stat.getAvailableBytes() / 1073741824d);
        } catch (Exception ignored) {
            phone.storage = "—";
        }
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        try {
            phone.bluetooth = adapter != null && adapter.isEnabled();
        } catch (SecurityException denied) {
            phone.bluetooth = false;
        }
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        phone.background = power != null && power.isIgnoringBatteryOptimizations(getPackageName());
        return phone;
    }

    private Screen.NetState netState() {
        Screen.NetState net = new Screen.NetState();
        net.ip = localAddress();
        net.host = hostOf(new Store(this).printerUrl());
        net.subnet = subnetOf(net.ip, net.host);
        net.latency = state.latency;
        net.screen = state.bluetooth;
        return net;
    }

    private static Context appContext;

    static void hold(Context context) {
        if (context != null) {
            appContext = context.getApplicationContext();
        }
    }

    /** 读系统当前媒体会话：歌名、歌手、进度，外加音源应用与输出设备。 */
    static Screen.MusicState musicState() {
        return musicState(appContext);
    }

    static Screen.MusicState musicState(Context given) {
        Screen.MusicState st = new Screen.MusicState();
        Context context = given != null ? given.getApplicationContext() : appContext;
        if (context == null) {
            st.hint = "还没有上下文";
            return st;
        }
        try {
            android.media.session.MediaSessionManager manager =
                    (android.media.session.MediaSessionManager)
                            context.getSystemService(Context.MEDIA_SESSION_SERVICE);
            android.content.ComponentName listener =
                    new android.content.ComponentName(context, MediaListenerService.class);
            java.util.List<android.media.session.MediaController> sessions =
                    manager == null ? null : manager.getActiveSessions(listener);
            if (sessions != null) {
                android.media.session.MediaController chosen = null;
                for (android.media.session.MediaController controller : sessions) {
                    android.media.session.PlaybackState play = controller.getPlaybackState();
                    boolean active = play != null
                            && play.getState() == android.media.session.PlaybackState.STATE_PLAYING;
                    if (active) {
                        chosen = controller;
                        break;
                    }
                    if (chosen == null) {
                        chosen = controller;
                    }
                }
                if (chosen != null) {
                    android.media.MediaMetadata meta = chosen.getMetadata();
                    android.media.session.PlaybackState play = chosen.getPlaybackState();
                    if (meta != null) {
                        st.title = text(meta, android.media.MediaMetadata.METADATA_KEY_TITLE);
                        st.artist = text(meta, android.media.MediaMetadata.METADATA_KEY_ARTIST);
                        st.duration = meta.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION);
                    }
                    if (play != null) {
                        st.playing = play.getState()
                                == android.media.session.PlaybackState.STATE_PLAYING;
                        st.position = play.getPosition();
                    }
                    st.source = appLabel(context, chosen.getPackageName());
                }
            }
        } catch (SecurityException denied) {
            st.hint = "未授权：设置里开「通知使用权」";
        } catch (Exception error) {
            st.hint = "读取播放信息失败";
        }

        // 媒体会话拿不到歌名时，用通知里抓到的快照顶上（有些机型会话拿不到）
        if (st.title == null || st.title.isEmpty()) {
            long age = System.currentTimeMillis() - MediaListenerService.stamp;
            if (MediaListenerService.stamp > 0 && age < 10 * 60 * 1000L) {
                st.title = MediaListenerService.title;
                st.text = MediaListenerService.text;
                String detail = MediaListenerService.text == null ? "" : MediaListenerService.text;
                int dash = detail.indexOf(" - ");
                if (dash > 0) {
                    st.artist = detail.substring(0, dash);
                } else {
                    st.artist = detail;
                }
                st.source = appLabel(context, MediaListenerService.pkg);
                try {
                    android.media.AudioManager audio = (android.media.AudioManager)
                            context.getSystemService(Context.AUDIO_SERVICE);
                    st.playing = audio != null && audio.isMusicActive();
                } catch (Exception ignored) {
                    // 播放状态拿不到就按未播放算
                }
            }
        }

        if (st.title == null || st.title.isEmpty()) {
            // 能听到声音但读不到歌名时，至少给出提示而不是一片空
            try {
                android.media.AudioManager audio = (android.media.AudioManager)
                        context.getSystemService(Context.AUDIO_SERVICE);
                if (audio != null && audio.isMusicActive() && st.hint.isEmpty()) {
                    st.hint = "有音乐在播，但读不到歌名";
                }
            } catch (Exception ignored) {
                // 读不到就算了
            }
        }
        st.output = audioOutput(context);
        return st;
    }

    private static String text(android.media.MediaMetadata meta, String key) {
        CharSequence value = meta.getText(key);
        return value == null ? "" : value.toString();
    }

    private static String appLabel(Context context, String packageName) {
        try {
            android.content.pm.PackageManager pm = context.getPackageManager();
            return String.valueOf(pm.getApplicationLabel(
                    pm.getApplicationInfo(packageName, 0)));
        } catch (Exception error) {
            return packageName;
        }
    }

    /** 当前声音从哪儿出来：蓝牙还是手机扬声器。 */
    private static String audioOutput(Context context) {
        try {
            android.media.AudioManager audio =
                    (android.media.AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (audio != null) {
                for (android.media.AudioDeviceInfo device
                        : audio.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)) {
                    if (device.getType() == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                            && device.isSink()) {
                        return "蓝牙 " + String.valueOf(device.getProductName());
                    }
                }
            }
        } catch (Exception ignored) {
            // 取不到就按扬声器算
        }
        return "手机扬声器";
    }

    private String clockNote() {
        Printer.Reading reading = state.reading;
        if (reading == null || reading.remain <= 0) {
            return "";
        }
        long minutes = reading.remain / 60L;
        return "剩余 " + (minutes / 60) + "h " + (minutes % 60) + "m"
                + (reading.eta.isEmpty() ? "" : " · " + reading.eta + " 完成");
    }

    private void ensureWeather() {
        if (weatherBusy || !Weather.stale()) {
            return;
        }
        double[] spot = location;
        if (spot == null || spot.length < 2) {
            return;
        }
        weatherBusy = true;
        final double latitude = spot[0];
        final double longitude = spot[1];
        final String place = spot.length > 2 && spot[2] > 0 ? "当前位置" : "佛山（默认）";
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Weather.fetch(latitude, longitude, place);
                } catch (Exception error) {
                    Logs.write("天气获取失败：" + error.getMessage());
                } finally {
                    weatherBusy = false;
                }
            }
        }, "weather").start();
    }

    private String localAddress() {
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) {
                    continue;
                }
                String name = nif.getName();
                if (name == null || !name.startsWith("wlan")) {
                    continue;
                }
                for (InterfaceAddress entry : nif.getInterfaceAddresses()) {
                    InetAddress address = entry.getAddress();
                    if (address instanceof Inet4Address) {
                        return address.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
            // 无网络
        }
        return "";
    }

    private static String hostOf(String url) {
        try {
            String host = Uri.parse(url).getHost();
            return host == null ? "" : host;
        } catch (Exception error) {
            return "";
        }
    }

    private static String subnetOf(String ip, String host) {
        if (ip == null || ip.isEmpty() || host.isEmpty()
                || !ip.contains(".") || !host.contains(".")) {
            return "—";
        }
        String mine = ip.substring(0, ip.lastIndexOf('.'));
        String theirs = host.substring(0, host.lastIndexOf('.'));
        return mine.equals(theirs) ? "与打印机同段" : "与打印机不同段";
    }

    /**
     * 打印中按用户设定的节奏走，其它状态放慢：
     * 完成、待机、离线时没必要每 10 秒问一次打印机。
     */
    /** 模型页才去取缩略图，且同一文件不重复下载；切页回来会复用缓存。 */
    private Bitmap thumbnail() {
        Printer.Reading reading = state.reading;
        String file = reading == null ? "" : reading.file;
        if (file.isEmpty()) {
            return null;
        }
        synchronized (THUMB_LOCK) {
            boolean expired = System.currentTimeMillis() - thumbAt > THUMB_TTL;
            if (file.equals(thumbFile) && thumb != null && !expired) {
                return thumb;
            }
            if (PAGE.get() != Screen.PAGE_MODEL && thumb != null && file.equals(thumbFile)) {
                return thumb;
            }
        }
        Bitmap loaded = Printer.thumbnail(storeUrl(), file);
        synchronized (THUMB_LOCK) {
            if (loaded != null) {
                thumb = loaded;
                thumbFile = file;
                thumbAt = System.currentTimeMillis();
            }
            return thumb;
        }
    }

    private String storeUrl() {
        return baseUrl;
    }

    private int pollSeconds(Store store) {
        if (PAGE.get() != Screen.PAGE_PRINTER) {
            return store.refresh();
        }
        Printer.Reading reading = state.reading;
        String printerState = reading == null ? "" : reading.state;
        boolean busy = "printing".equals(printerState) || "paused".equals(printerState);
        return busy ? store.refresh() : Math.max(store.refresh(), 15);
    }

    /** 分小步等待，页面被切换时立刻返回，做到切换即时生效。 */
    /** 滚动偏移：按时间算，不存状态，切页回来也是连续的。 */
    private int scrollOffset() {
        return (int) (System.currentTimeMillis() / 55L);
    }

    private void idleMs(long millis) {
        long deadline = System.currentTimeMillis() + millis;
        int seen = PAGE.get();
        while (running && System.currentTimeMillis() < deadline) {
            if (PAGE.get() != seen) {
                return;
            }
            try {
                Thread.sleep(Math.min(60L, Math.max(10L, deadline - System.currentTimeMillis())));
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
                running = false;
                return;
            }
        }
    }

    private void idle(int seconds) {
        long deadline = System.currentTimeMillis() + seconds * 1000L;
        int seen = PAGE.get();
        while (running && System.currentTimeMillis() < deadline) {
            if (PAGE.get() != seen) {
                return;
            }
            try {
                Thread.sleep(150L);
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
                running = false;
                return;
            }
        }
    }

    private void closeLink() {
        if (link != null) {
            link.close();
            link = null;
        }
    }

    private boolean startForegroundCompat() {
        try {
            Notification.Builder builder;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                NotificationChannel channel = new NotificationChannel(CHANNEL, "投屏服务",
                        NotificationManager.IMPORTANCE_LOW);
                channel.setShowBadge(false);
                manager.createNotificationChannel(channel);
                builder = new Notification.Builder(this, CHANNEL);
            } else {
                builder = new Notification.Builder(this);
            }
            builder.setContentTitle("mini too")
                    .setContentText(state.status)
                    .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                    .setOngoing(true);
            Notification notification = builder.build();
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            } else {
                startForeground(1, notification);
            }
            return true;
        } catch (Exception error) {
            Logs.write("前台服务启动失败：" + message(error));
            running = false;
            state.running = false;
            state.status = "启动失败";
            state.error = "前台服务起不来：" + message(error) + "（多半是蓝牙权限没给）";
            stopSelf();
            return false;
        }
    }

    private void refreshNotification() {
        try {
            NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            Notification.Builder builder;
            if (Build.VERSION.SDK_INT >= 26) {
                builder = new Notification.Builder(this, CHANNEL);
            } else {
                builder = new Notification.Builder(this);
            }
            builder.setContentTitle("mini too")
                    .setContentText(state.status)
                    .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                    .setOngoing(true);
            manager.notify(1, builder.build());
        } catch (Exception ignored) {
            // 通知更新失败不影响投屏
        }
    }

    private static String stamp() {
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
    }

    private static String message(Exception error) {
        String text = error.getMessage();
        return text == null || text.isEmpty() ? error.toString() : text;
    }
}
