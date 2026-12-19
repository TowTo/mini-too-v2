<div align="center">

![mini too](docs/hero.png)

**把打印进度，投到 160 × 128 的小屏上。**

一个只为「抬头就能看到」而生的 Android 应用：从 Klipper / Moonraker 读取打印状态，实时渲染成像素画面，经经典蓝牙推送到 Divoom MiniToo 的小屏。

[![Platform](https://img.shields.io/badge/platform-Android%207.0%2B-3DDC84?logo=android&logoColor=white)](#安装)
[![Target](https://img.shields.io/badge/target-API%2034-70D9ED)](#安装)
[![License](https://img.shields.io/badge/license-MIT-6FE8B9)](LICENSE)
[![Printer](https://img.shields.io/badge/printer-Klipper%20%2B%20Moonraker-FFA05A)]()

**七页信息 · 四种风格 · 3×3 网格一屏全见 · 只在画面变化时推屏 · 只读不越权**

</div>

---

## 它解决什么

打印机动辄几小时，跑起来以后人就不想一直盯着电脑屏幕。mini too 把最该看的那几个数字——进度、双温、层数、剩余时间——搬到桌上一块 160×128 的小屏里，抬眼即见，不占电脑、不打断手头的活。

这是 **V2**，独立成仓。和 [V1](https://github.com/TowTo/mini-too) 比，多了模型页和音乐页，首页换成了 3×3 网格加信息预览，布局不再写死尺寸、按屏幕自适应。

整机一个 APK，无 Gradle、无第三方库、无云端账号。所有配置只存在本机。

---

## 七页屏幕

<p align="center"><img src="docs/screens.png" alt="七页屏幕" /></p>

每张卡片就是该页面的实时缩略图，点中即投屏，切页到上屏不到一秒。

| 页面 | 关键信息 |
| --- | --- |
| **打印机** | 百分比 · 进度条 · 喷嘴与热床温度（按状态变色）· 层数 · Z 高度 · 耗材用量 · 剩余与预计完成 |
| **模型** | 切片内嵌缩略图 · 进度 · 风扇转速 · 喷嘴功率 |
| **手机** | 电量（低于 20% 转红）· 电池温度 · 可用存储 · 蓝牙状态 · 后台常驻 |
| **网络** | 本机 Wi-Fi IP · 是否与打印机同网段 · 打印机地址 · Moonraker 延迟 · 屏幕连接 |
| **天气** | 当前温度与天气 · 今日最高最低 · 湿度风速 · 更新时间（open-meteo，十分钟缓存） |
| **时间** | 大号时钟 · 日期星期 · 本单剩余与预计完成 |
| **音乐** | 音源 App · 歌名（过长自动降字号断两行）· 歌手 · 进度条与时间 · 播放状态 · 输出设备 |

各页独立取数：打印机没接、Moonraker 不通，只影响打印机页，其余照常刷新。

音乐页读的是系统媒体会话（`MediaSessionManager`）和通知，第一次切到这一页会自动跳转一次「通知使用权」授权页；不给也不影响其它页。

---

## 首页：一屏三段

**LCD 预览**在最上面，显示当前页的真实画面，按 160×128 的整数倍放大（2~6 倍）——非整倍缩放会插出杂色，所以不做半档。倍率不写死：排完版后按剩余高度自动算，换屏幕尺寸、换字号都不用重新调。

中间是**信息预览**，当前这一页的详细数据卡。高度跟着内容走，切到哪页就按哪页撑开，不会再被裁掉一截。

下面是 **3×3 的缩略图网格**：七张页面卡加两个空位，三列三行，行高按权重平分剩余高度，把屏幕占满，不用横向滑动。

网格顺序：打印机 / 模型 / 手机 ｜ 网络 / 天气 / 时间 ｜ 音乐。

底部固定「设置 / 诊断 / 开始投屏」，中间夹一条传输监视：实时波形加帧数、耗时、最后一次错误。

---

## 打印机页 · 四种风格

<p align="center"><img src="docs/styles.png" alt="四种风格" /></p>

同一份数据，四种信息密度，设置栏一键切换：**紧凑总览** / **分区卡片** / **大数字仪表** / **四宫格数据墙**。

---

## 安装

1. 手机与 MiniToo 先在系统蓝牙里配对，连接 `Divoom MiniToo-Audio`。
2. 安装 [Releases](https://github.com/TowTo/mini-too-v2/releases) 里的 `mini-too.apk`。若系统拦截，允许「安装未知来源应用」。
3. 首次打开授予蓝牙权限与通知权限。

> **Android 12 以后，蓝牙权限不叫「蓝牙」，叫「附近的设备」。**
> 路径：设置 → 应用 → mini too → 权限 → 附近的设备。未授予时界面顶部会出现橙色提示条与「打开权限设置」按钮。

最低支持 Android 7.0（API 24），目标 API 34。

---

## 使用

1. Moonraker 地址默认填 `http://192.168.68.115:7125`，改成你打印机的实际 IP，**末尾不加斜杠**。
2. 在设备下拉里选 MiniToo。已配对的自动列出，带 minitoo 字样的排在最前。
3. 刷新间隔填 10 到 30 秒。
4. 点「开始投屏」，前台服务常驻，通知栏可看状态。
5. 点「允许后台常驻」加入电池优化白名单，否则部分 ROM 会杀掉服务。

> 屏幕只吃经典蓝牙，**同一时间只能连一台主机**。手机投屏前，先把电脑上的伴侣程序断开，否则两边会互相踢。

---

## 可调参数

全部存本机（`SharedPreferences`），不联网同步。设置页可改，代码对应 `Store.java`。

| 参数 | 默认值 | 范围 | 说明 |
| --- | --- | --- | --- |
| `printer_url` | `http://192.168.68.115:7125` | 任意合法地址 | Moonraker 地址，末尾不带斜杠 |
| `mac` | 空 | 蓝牙 MAC | 屏幕设备地址，从下拉选中后写入 |
| `refresh` | `10` 秒 | 5 ~ 600 | 刷新间隔。打印中按此节奏，待机、离线自动放慢 |
| `budget` | `4350` 字节 | 3000 ~ 20000 | 单帧 JPEG 字节预算。调大画质更清楚，但设备可能拒绝，改坏了改回 4350 |
| `style` | `1` | 1 ~ 4 | 打印机页风格档位 |
| `theme` | `0` | 0 ~ 3 | 界面配色档位（对着手机屏看的那套） |
| `simulate` | 关闭 | 开 / 关 | 模拟模式：打印机页用假数据，进度自动推进、结束转绿，方便离线看效果 |

协议层固定常量（见 `Link.java`）：

| 常量 | 值 | 含义 |
| --- | --- | --- |
| `CHUNK_SIZE` | 256 字节 | 每块图像数据长度 |
| `CHUNK_RESEND_LIMIT` | 6 | 单块最多重发次数 |
| `TRANSFER_BUDGET_MS` | 45000 毫秒 | 整帧传输时间预算 |
| JPEG 质量档 | 84 → 12 共 19 档 | 从高往低试，塞进预算就停 |

---

## 数据流

<p align="center"><img src="docs/flow.png" alt="数据流" /></p>

打印机（Moonraker）→ 手机（只读渲染）→ MiniToo（蓝牙小屏）。全程局域网，不上云、不写打印机、不下发控制指令。

天气另走 open-meteo 的公开接口，音乐读系统媒体会话，两者失败只影响各自那一页。

---

## 连接不上先看两处

界面中部的「手机与运行状态」实时显示 Wi-Fi 地址、蓝牙开关、屏幕连接、打印机是否在线、上屏帧数与最近一次传输耗时、最近一次错误。网段不一致一眼能看出。

「连接诊断」会依次检查并逐行输出结论：蓝牙权限 → 蓝牙开关 → 设备配对 → Moonraker 连通（带耗时与状态）→ 蓝牙通道 → 推一张当前画面并等设备确认。最后一行给出总结。

诊断会占用蓝牙，点诊断时会先停掉投屏，释放通道后再开始。

---

## 从源码构建

不依赖 Gradle，直接调用 SDK 工具链：

```bash
ANDROID_SDK=/opt/android-sdk ./build.sh
```

需要 **JDK 17**、**android-34 平台**、**build-tools 34.0.0**。脚本自动生成签名密钥 `minitoo.jks`；换机器编译请保留同一个密钥，否则覆盖安装会失败。

```
src/ai/yunbuilds/minitoo/printer/
  MainActivity.java          界面、权限、状态面板与诊断入口
  ScreenService.java         前台服务、轮询循环、推屏判重
  Link.java                  蓝牙 RFCOMM、帧编解码、分块重传
  Printer.java               Moonraker 取数与切片缩略图
  Screen.java                160×128 画面绘制（七页 + 四种风格）
  Diagnostic.java            分步自检
  Weather.java               open-meteo 天气
  MediaListenerService.java  通知监听（音乐页的音源与歌名）
  Store.java                 本机配置
  WaveView.java              传输波形
  ScreenThumb.java           预览缩略图控件
  Logs.java                  运行日志
AndroidManifest.xml
res/values/strings.xml
assets/pixel.ttf              内置像素字体（Zpix，OFL 授权）
build.sh                      无 Gradle 构建脚本
```

---

## 协议移植说明

屏幕通道与 `minitoo-ai-desktop` 的 `minitoo.py` 逐字节对齐，已交叉验证：

- 帧格式：`01 | 长度(u16 LE) | 命令 | 内容 | 校验(u16 LE) | 02`
- 图片命令 `0x8B`，START 内容为 `0x00 + 总长(u32 LE)`
- 分块：`0x01 + 总长(u32 LE) + 块序号(u16 LE) + 256 字节`，块间隔 60ms
- 设备应答：READY `04 8b 55 00 01`、重发 `04 8b 55 01 + 序号`、最终确认 `04 bd 55 13 01 05 00`
- 图像为 160×128 JPEG，质量从 84 逐级降到 12，直到不超过预算
- 同块最多重发 6 次，整帧 45 秒预算

ACK 归属沿用原项目做法：发最后一块之前让在途字节落地并记录偏移，之后的确认才算这一帧的。设备协议没有事务编号，这一步不能省。

与桌面版的差异：Android 的 `BluetoothSocket` 没有公开的读超时接口，因此改为独立读线程持续收取、发送侧按时间窗轮询，语义等价。

蓝牙连接按三档递降：SDP 查询 → 免认证 SDP（`createInsecureRfcommSocketToServiceRecord`）→ 反射强指通道 1。中间这档是公开接口，反射那档在 Android 9 以后常被隐藏 API 限制拦掉，所以不能只留前后两档。

---

## 已知限制

- 只支持静态画面，没有原生动图
- 打印机必须是 Klipper + Moonraker。Marlin + OctoPrint 需改 `Printer.java` 的取数接口
- Moonraker 必须在局域网可达，且没有限制来源 IP
- 画面为 160×128 固定尺寸，其它分辨率屏幕不适用
- 音乐页只读系统媒体会话，部分把播放信息藏在私有通道里的 App 取不到歌名

---

## 许可证

MIT License，详见 [LICENSE](LICENSE)。
