package ai.yunbuilds.minitoo.printer;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * MiniToo 的经典蓝牙屏幕通道：RFCOMM、160×128 静态 JPEG、256 字节分块。
 * 帧格式与设备应答时序照原项目 minitoo.py 移植，不做改动。
 */
final class Link {

    static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    private static final int IMAGE_COMMAND = 0x8B;
    private static final int CHUNK_SIZE = 256;
    private static final int CHUNK_RESEND_LIMIT = 6;
    /** 单帧字节预算，可调；设备能不能吃下更大的帧要靠实测。 */
    private static volatile int budget = 4350;

    static void setBudget(int bytes) {
        budget = Math.max(3000, Math.min(20000, bytes));
    }

    static int budget() {
        return budget;
    }
    private static final int MAX_FRAME_BUFFER = 32768;
    private static final int TRANSFER_BUDGET_MS = 45000;

    /** 最近一次实际使用的 JPEG 质量，写日志用。 */
    static volatile int lastQuality = -1;

    private static final byte[] READY = {0x04, (byte) 0x8b, 0x55, 0x00, 0x01};
    private static final byte[] RESEND_PREFIX = {0x04, (byte) 0x8b, 0x55, 0x01};
    private static final byte[] FINAL_ACK = {0x04, (byte) 0xbd, 0x55, 0x13, 0x01, 0x05, 0x00};

    private final String mac;
    private BluetoothSocket socket;
    private OutputStream output;
    private Reader reader;

    Link(String mac) {
        this.mac = mac == null ? "" : mac;
    }

    boolean isConnected() {
        return socket != null && socket.isConnected();
    }

    void connect() throws IOException {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            throw new IOException("本机不支持蓝牙");
        }
        try {
            if (!adapter.isEnabled()) {
                throw new IOException("请先打开蓝牙");
            }
            try {
                // isDiscovering / cancelDiscovery 在 Android 12+ 属于 BLUETOOTH_SCAN，
                // 本应用不做扫描，没声明该权限；这里失败不该影响后续连接。
                if (adapter.isDiscovering()) {
                    adapter.cancelDiscovery();
                }
            } catch (SecurityException ignored) {
                // 忽略：只影响连接速度，不影响能否建立 RFCOMM
            }
            BluetoothDevice device;
            try {
                device = adapter.getRemoteDevice(mac);
            } catch (IllegalArgumentException error) {
                throw new IOException("蓝牙地址无效，请重新选择设备");
            }
            // 三档：SDP 查询 → 免认证 SDP → 直接指定通道 1。
            // 中间这档是公开接口，反射强指通道在 Android 9 以后常被隐藏 API 限制拦掉。
            BluetoothSocket candidate = null;
            IOException failure = null;
            long startedAt = System.currentTimeMillis();
            for (int attempt = 0; attempt < 3 && candidate == null; attempt++) {
                BluetoothSocket opened = null;
                try {
                    if (attempt == 0) {
                        opened = device.createRfcommSocketToServiceRecord(SPP);
                    } else if (attempt == 1) {
                        opened = device.createInsecureRfcommSocketToServiceRecord(SPP);
                    } else {
                        opened = channelOne(device);
                    }
                    opened.connect();
                    candidate = opened;
                    Logs.write("rfcomm 第" + (attempt + 1) + "档成功 "
                            + (System.currentTimeMillis() - startedAt) + "ms " + mac);
                } catch (IOException error) {
                    failure = error;
                    Logs.write("rfcomm 第" + (attempt + 1) + "档失败：" + error.getMessage());
                    if (opened != null) {
                        try {
                            opened.close();
                        } catch (IOException ignored) {
                            // 换下一档
                        }
                    }
                }
            }
            if (candidate == null) {
                throw new IOException("连不上屏幕：" + (failure == null ? "未知原因" : failure.getMessage()));
            }
            socket = candidate;
            output = socket.getOutputStream();
            reader = new Reader(socket.getInputStream());
        } catch (SecurityException error) {
            close();
            throw new IOException("缺少蓝牙权限，请在系统设置里授权");
        }
    }

    void close() {
        Reader current = reader;
        reader = null;
        BluetoothSocket socketRef = socket;
        socket = null;
        output = null;
        if (current != null) {
            current.stop();
        }
        if (socketRef != null) {
            try {
                socketRef.close();
            } catch (IOException ignored) {
                // 关闭失败不影响下一次重连
            }
        }
    }

    /** 一次成功传输的统计，用来在状态界面里显示。 */
    static final class Transfer {
        final int bytes;
        final int chunks;
        final int millis;
        /** 实际使用的 JPEG 质量档。 */
        final int quality;
        /** 把发出去的 JPEG 解回来，就是设备真正显示的样子。 */
        final Bitmap shown;

        Transfer(int bytes, int chunks, int millis, int quality, Bitmap shown) {
            this.bytes = bytes;
            this.chunks = chunks;
            this.millis = millis;
            this.quality = quality;
            this.shown = shown;
        }
    }

    /** 把一帧画面推到 LCD，只有收到设备最终确认才算成功。 */
    Transfer upload(Bitmap bitmap) throws IOException {
        long started = System.currentTimeMillis();
        Reader stream = reader;
        if (stream == null || output == null) {
            throw new IOException("蓝牙未连接");
        }
        byte[] payload = lcdPayload(bitmap);
        int total = payload.length;
        int count = (total + CHUNK_SIZE - 1) / CHUNK_SIZE;
        byte[][] chunks = new byte[count][];
        for (int index = 0; index < count; index++) {
            int begin = index * CHUNK_SIZE;
            int end = Math.min(total, begin + CHUNK_SIZE);
            byte[] body = new byte[1 + 4 + 2 + (end - begin)];
            body[0] = 0x01;
            putLE32(body, 1, total);
            body[5] = (byte) (index & 0xFF);
            body[6] = (byte) ((index >> 8) & 0xFF);
            System.arraycopy(payload, begin, body, 7, end - begin);
            chunks[index] = packet(IMAGE_COMMAND, body);
        }
        Logs.write("上传开始 " + total + " 字节 / " + count + " 块");
        byte[] startBody = new byte[5];
        startBody[0] = 0x00;
        putLE32(startBody, 1, total);

        stream.health();
        int startFloor = stream.received();
        write(packet(IMAGE_COMMAND, startBody));

        boolean ready = false;
        int ackFloor = -1;
        Set<Integer> sent = new HashSet<>();
        Map<Integer, Integer> retries = new HashMap<>();
        long finishBy = System.currentTimeMillis() + TRANSFER_BUDGET_MS;
        long deadline = System.currentTimeMillis() + 8000L;

        while (true) {
            Frame frame = stream.next(deadline);
            if (frame == null) {
                break;
            }
            if (frame.offset < startFloor) {
                continue;
            }
            if (Arrays.equals(frame.body, FINAL_ACK) && ackFloor >= 0 && frame.offset >= ackFloor) {
                int quality = lastQuality;
                Bitmap shown = decodeShown(payload, bitmap);
                Transfer done = new Transfer(total, count,
                        (int) (System.currentTimeMillis() - started), quality, shown);
                Logs.write("上传确认 " + done.bytes + " 字节 / " + done.chunks + " 块 / "
                        + done.millis + "ms / 画质 " + lastQuality);
                return done;
            }
            int[] indices;
            if (Arrays.equals(frame.body, READY) && !ready) {
                ready = true;
                indices = new int[count];
                for (int index = 0; index < count; index++) {
                    indices[index] = index;
                }
            } else if (ready && frame.body.length == 6 && startsWith(frame.body, RESEND_PREFIX)) {
                int index = (frame.body[4] & 0xFF) | ((frame.body[5] & 0xFF) << 8);
                if (index >= count) {
                    throw fail("设备请求了越界分块");
                }
                Integer previous = retries.get(index);
                int attempt = (previous == null ? 0 : previous) + 1;
                retries.put(index, attempt);
                if (attempt > CHUNK_RESEND_LIMIT) {
                    throw fail("分块重发超过上限");
                }
                indices = new int[]{index};
            } else {
                continue;
            }
            for (int index : indices) {
                if (System.currentTimeMillis() >= finishBy) {
                    throw fail("画面传输超出时间预算");
                }
                // 设备协议没有事务编号，发最后一块之前让在途字节落地，
                // 之后的确认才属于这一帧。
                if (ackFloor < 0 && !sent.contains(index) && sent.size() == count - 1) {
                    stream.collect();
                    ackFloor = stream.received();
                }
                write(chunks[index]);
                sent.add(index);
                pause(60L);
            }
            deadline = Math.min(finishBy, System.currentTimeMillis() + 12000L);
        }
        if (!ready) {
            throw fail("START 后设备没有请求画面");
        }
        throw fail("设备最终确认缺失 " + sent.size() + "/" + count);
    }

    private static IOException fail(String message) {
        Logs.write("上传失败：" + message);
        return new IOException(message);
    }

    private void write(byte[] data) throws IOException {
        if (output == null) {
            throw new IOException("蓝牙未连接");
        }
        output.write(data);
        output.flush();
    }

    private static BluetoothSocket channelOne(BluetoothDevice device) throws IOException {
        try {
            Method method = device.getClass().getMethod("createRfcommSocket", int.class);
            Object result = method.invoke(device, 1);
            if (result instanceof BluetoothSocket) {
                return (BluetoothSocket) result;
            }
        } catch (Exception ignored) {
            // 落到下面的统一报错
        }
        throw new IOException("无法在通道 1 建立连接");
    }

    /** 只留 JPEG 段再解码，拿到设备视角的画面，供预览比对。 */
    private static Bitmap decodeShown(byte[] payload, Bitmap fallback) {
        try {
            int offset = 11;
            int length = payload.length - offset;
            if (length <= 0) {
                return fallback;
            }
            byte[] jpeg = new byte[length];
            System.arraycopy(payload, offset, jpeg, 0, length);
            Bitmap decoded = BitmapFactory.decodeByteArray(jpeg, 0, length);
            return decoded != null ? decoded : fallback;
        } catch (Exception ignored) {
            return fallback;
        }
    }

    /** 160×128 横向 JPEG，质量逐级下降，直到塞进 4350 字节的传输预算。 */
    static byte[] lcdPayload(Bitmap bitmap) throws IOException {
        if (bitmap.getWidth() != 160 || bitmap.getHeight() != 128) {
            throw new IOException("需要 160×128 的画面");
        }
        // 档位放细，能保住更高画质就绝不往下掉
        int[] qualities = {84, 81, 78, 75, 72, 69, 66, 63, 60, 57, 54, 50, 46, 42, 36, 30, 24, 16, 12};
        for (int quality : qualities) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, buffer);
            byte[] jpeg = buffer.toByteArray();
            if (jpeg.length > budget) {
                continue;
            }
            lastQuality = quality;
            byte[] result = new byte[11 + jpeg.length];
            byte[] head = {0x23, 0x01, 0x00, 0x00, 0x08, 0x0a, 0x01};
            System.arraycopy(head, 0, result, 0, head.length);
            result[7] = (byte) ((jpeg.length >>> 24) & 0xFF);
            result[8] = (byte) ((jpeg.length >>> 16) & 0xFF);
            result[9] = (byte) ((jpeg.length >>> 8) & 0xFF);
            result[10] = (byte) (jpeg.length & 0xFF);
            System.arraycopy(jpeg, 0, result, 11, jpeg.length);
            return result;
        }
        throw new IOException("画面压不进传输预算");
    }

    static byte[] packet(int command, byte[] body) {
        int declared = body.length + 3;
        byte[] head = new byte[3 + body.length];
        head[0] = (byte) (declared & 0xFF);
        head[1] = (byte) ((declared >> 8) & 0xFF);
        head[2] = (byte) command;
        System.arraycopy(body, 0, head, 3, body.length);
        int sum = 0;
        for (byte value : head) {
            sum += value & 0xFF;
        }
        sum &= 0xFFFF;
        byte[] frame = new byte[1 + head.length + 3];
        frame[0] = 0x01;
        System.arraycopy(head, 0, frame, 1, head.length);
        frame[frame.length - 3] = (byte) (sum & 0xFF);
        frame[frame.length - 2] = (byte) ((sum >> 8) & 0xFF);
        frame[frame.length - 1] = 0x02;
        return frame;
    }

    private static void putLE32(byte[] target, int offset, int value) {
        target[offset] = (byte) (value & 0xFF);
        target[offset + 1] = (byte) ((value >> 8) & 0xFF);
        target[offset + 2] = (byte) ((value >> 16) & 0xFF);
        target[offset + 3] = (byte) ((value >> 24) & 0xFF);
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) {
            return false;
        }
        for (int index = 0; index < prefix.length; index++) {
            if (data[index] != prefix[index]) {
                return false;
            }
        }
        return true;
    }

    static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    static final class Frame {
        final int offset;
        final byte[] body;

        Frame(int offset, byte[] body) {
            this.offset = offset;
            this.body = body;
        }
    }

    /**
     * 一条有界流解析器，处理 RFCOMM 上的粘包与拆包。
     * 读线程只负责把字节收进缓冲，解析与发送在调用方线程，避免抢 socket。
     */
    static final class Reader {

        private final InputStream input;
        private final Object lock = new Object();
        private byte[] buffer = new byte[4096];
        private int length;
        private int consumed;
        private volatile IOException failure;
        private Thread pump;

        Reader(InputStream input) {
            this.input = input;
            pump = new Thread(new Runnable() {
                @Override
                public void run() {
                    byte[] chunk = new byte[2048];
                    try {
                        while (true) {
                            int count = Reader.this.input.read(chunk);
                            if (count < 0) {
                                throw new IOException("蓝牙连接已断开");
                            }
                            append(chunk, count);
                        }
                    } catch (IOException error) {
                        failure = error;
                    }
                }
            }, "minitoo-reader");
            pump.setDaemon(true);
            pump.start();
        }

        void stop() {
            if (pump != null) {
                pump.interrupt();
                pump = null;
            }
        }

        int received() {
            synchronized (lock) {
                return consumed + length;
            }
        }

        Frame next(long deadline) throws IOException {
            while (true) {
                if (failure != null) {
                    throw failure;
                }
                Frame frame = poll();
                if (frame != null) {
                    return frame;
                }
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    return null;
                }
                pause(Math.min(left, 10L));
            }
        }

        /** 读线程一直在收，这里只是给在途字节一点落地时间。 */
        void collect() {
            pause(25L);
        }

        void health() {
            pause(25L);
            while (poll() != null) {
                // 丢弃上一帧残留的应答
            }
        }

        Frame poll() {
            synchronized (lock) {
                while (length > 0) {
                    int start = -1;
                    for (int index = 0; index < length; index++) {
                        if (buffer[index] == 0x01) {
                            start = index;
                            break;
                        }
                    }
                    if (start < 0) {
                        consumed += length;
                        length = 0;
                        return null;
                    }
                    if (start > 0) {
                        consumed += start;
                        shift(start);
                    }
                    if (length < 3) {
                        return null;
                    }
                    int declared = (buffer[1] & 0xFF) | ((buffer[2] & 0xFF) << 8);
                    if (declared < 3 || declared > 512) {
                        consumed += 1;
                        shift(1);
                        continue;
                    }
                    int total = declared + 4;
                    if (length < total) {
                        return null;
                    }
                    if (buffer[total - 1] != 0x02) {
                        consumed += 1;
                        shift(1);
                        continue;
                    }
                    int expected = (buffer[total - 3] & 0xFF) | ((buffer[total - 2] & 0xFF) << 8);
                    int sum = 0;
                    for (int index = 1; index < total - 3; index++) {
                        sum += buffer[index] & 0xFF;
                    }
                    if ((sum & 0xFFFF) != expected) {
                        consumed += 1;
                        shift(1);
                        continue;
                    }
                    byte[] body = Arrays.copyOfRange(buffer, 3, total - 3);
                    int offset = consumed;
                    consumed += total;
                    shift(total);
                    return new Frame(offset, body);
                }
                return null;
            }
        }

        private void append(byte[] chunk, int count) throws IOException {
            synchronized (lock) {
                if (length + count > MAX_FRAME_BUFFER) {
                    throw new IOException("蓝牙接收缓冲超限");
                }
                if (length + count > buffer.length) {
                    int size = buffer.length;
                    while (size < length + count) {
                        size *= 2;
                    }
                    buffer = Arrays.copyOf(buffer, Math.min(size, MAX_FRAME_BUFFER));
                }
                System.arraycopy(chunk, 0, buffer, length, count);
                length += count;
            }
        }

        private void shift(int count) {
            if (count <= 0) {
                return;
            }
            if (count >= length) {
                length = 0;
                return;
            }
            System.arraycopy(buffer, count, buffer, 0, length - count);
            length -= count;
        }
    }
}
