package ai.yunbuilds.minitoo.printer;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 分步自检：把「连不上」拆成能看懂的一行一行。 */
final class Diagnostic {

    interface Sink {
        void line(String text);
    }

    private Diagnostic() {
    }

    static void run(Context context, String mac, String url, Sink sink) {
        sink.line("诊断 " + stamp());

        if (Build.VERSION.SDK_INT >= 31
                && context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            sink.line("✗ 「附近的设备」权限没给，后面的检查没意义");
            sink.line("  设置 → 应用 → mini too → 权限 → 附近的设备 → 允许");
            sink.line("  它在系统里不叫「蓝牙」，有的机型叫「邻近设备」");
            return;
        }
        sink.line("✓ 「附近的设备」权限已授予");

        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            sink.line("✗ 本机没有蓝牙");
            return;
        }
        if (!adapter.isEnabled()) {
            sink.line("✗ 蓝牙没打开");
            return;
        }
        sink.line("✓ 蓝牙已打开");

        if (mac == null || mac.isEmpty()) {
            sink.line("✗ 还没选屏幕设备");
            return;
        }

        BluetoothDevice device;
        try {
            device = adapter.getRemoteDevice(mac);
        } catch (IllegalArgumentException error) {
            sink.line("✗ 设备地址无效 " + mac);
            return;
        }

        boolean bonded;
        String name;
        try {
            bonded = device.getBondState() == BluetoothDevice.BOND_BONDED;
            name = device.getName();
        } catch (SecurityException denied) {
            sink.line("✗ 读设备信息被拒，权限不完整");
            return;
        }
        sink.line((bonded ? "✓ " : "✗ ") + (name == null ? mac : name)
                + (bonded ? " 已配对" : " 未配对，先去系统蓝牙里配对"));

        long tick = System.currentTimeMillis();
        Printer.Reading reading = null;
        try {
            reading = Printer.fetch(url);
            sink.line("✓ 打印机 " + (System.currentTimeMillis() - tick) + "ms · "
                    + reading.state + " · " + Math.round(reading.progress * 100f) + "%");
        } catch (Exception error) {
            sink.line("✗ 打印机不通：" + error.getMessage());
            sink.line("  手机要和打印机在同一网段，7125 端口不能被挡");
        }

        boolean linked = false;
        boolean presented = false;
        Link link = new Link(mac);
        tick = System.currentTimeMillis();
        try {
            link.connect();
            linked = true;
            sink.line("✓ 蓝牙通道建立 " + (System.currentTimeMillis() - tick) + "ms");
            try {
                if (reading == null) {
                    throw new IOException("没有打印数据，跳过上屏验证");
                }
                Link.Transfer transfer = link.upload(Screen.printer(reading, null));
                presented = true;
                sink.line("✓ 画面已上屏 · " + transfer.bytes + " 字节 / "
                        + transfer.chunks + " 块 / " + transfer.millis + "ms");
            } catch (IOException error) {
                sink.line("✗ 画面没被确认：" + error.getMessage());
            }
        } catch (IOException error) {
            sink.line("✗ 蓝牙连不上：" + error.getMessage());
            sink.line("  MiniToo 同时只能连一台主机，先断开电脑上的伴侣程序");
        } finally {
            link.close();
        }

        if (reading != null && presented) {
            sink.line("结论：两条链路都通，画面已被设备确认，可以开始投屏");
        } else if (reading != null && linked) {
            sink.line("结论：数据通、蓝牙能连，但画面没被设备确认，看上面的传输报错");
        } else if (reading != null) {
            sink.line("结论：打印数据正常，卡在蓝牙；先确认 MiniToo 没被电脑占用");
        } else if (presented) {
            sink.line("结论：蓝牙正常，卡在打印数据；检查 Moonraker 地址与网段");
        } else {
            sink.line("结论：两条链路都不通，先修蓝牙再修网络");
        }
    }

    private static String stamp() {
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
    }
}
