# mini too（V2）

把 Klipper 打印机（Voron）的状态推到 Divoom MiniToo 的 160×128 LCD 上。
V2 独立成仓，和 V1（[TowTo/mini-too](https://github.com/TowTo/mini-too)）的界面、页面数量都不一样。

## 装

1. 手机与 MiniToo 先配对：系统蓝牙设置里连 `Divoom MiniToo-Audio`。
2. 安装 `mini-too.apk`（允许「安装未知来源应用」）。
3. 首次打开授予蓝牙权限与通知权限。**Android 12 以后这个权限叫「附近的设备」**，
   路径是 设置 → 应用 → mini too → 权限 → 附近的设备。
4. 音乐页要读系统媒体会话，需要再给一次「通知使用权」。

最低 Android 7.0（API 24），目标 API 34。

## 界面结构

一屏三段，从上到下：

- **LCD 预览**：整数倍放大（2~6 倍）显示当前页的真实画面，排完版后按剩余高度自动取倍率，换机型不用手调。
- **信息预览**：当前页的详细数据卡，高度按内容自适应，切哪页撑哪页，不会被裁。
- **3×3 卡片网格**：七张页面的实时缩略图 + 两个空位，三行行高按权重平分剩余空间，点中即投屏。

网格顺序：打印机 / 模型 / 手机 ｜ 网络 / 天气 / 时间 ｜ 音乐。

底部是状态条（帧数、耗时、最后一次错误）和「设置 / 诊断 / 开始投屏」。

## 七页屏幕

| 页面 | 内容 |
| --- | --- |
| 打印机 | 百分比、进度条、喷嘴与热床温度、层数、Z、耗材、剩余与预计完成 |
| 模型 | 切片内嵌缩略图、打印进度、风扇、喷嘴功率 |
| 手机 | 电量（低于 20% 转红）、电池温度、可用存储、蓝牙、后台限制 |
| 网络 | 本机 Wi-Fi IP、是否与打印机同段、打印机地址、Moonraker 耗时、屏幕连接 |
| 天气 | 当前温度与天气、今日最高最低、湿度风速、更新时间（open-meteo，10 分钟缓存） |
| 时间 | 大号时钟、日期星期、本单剩余与预计完成 |
| 音乐 | 音源 App、歌名（过长自动降字号断两行）、歌手、进度条与时间、播放状态、输出设备 |

页面各自独立取数：打印机没接、Moonraker 不通只影响打印机页，其余页照常刷新推屏。

## 打印机页 · 四种风格

同一份数据，四种信息密度，设置栏一键切换：**紧凑总览** / **分区卡片** / **大数字仪表** / **四宫格数据墙**。

## 数据来源

只读 Moonraker 的 `GET /printer/objects/query?print_stats&display_status&extruder&heater_bed&gcode_move`
和 `GET /server/files/metadata`，不发任何控制指令、不改打印机状态、不联网上报。
天气走 open-meteo 公开接口；音乐读系统 MediaSession。

## 协议移植说明

屏幕通道与 minitoo-ai-desktop 的 `minitoo.py` 逐字节对齐：

- 帧格式 `01 | 长度(u16 LE) | 命令 | 内容 | 校验(u16 LE) | 02`
- 图片命令 `0x8B`，START 内容为 `0x00 + 总长(u32 LE)`
- 分块 `0x01 + 总长(u32 LE) + 块序号(u16 LE) + 256 字节`，块间隔 60ms
- 图像 160×128 JPEG，质量从 84 逐级降到 12，直到不超过 4350 字节

## 源码

```
AndroidManifest.xml
res/values/strings.xml   应用名
res/drawable/ic.png      图标
src/ai/yunbuilds/minitoo/printer/
  MainActivity.java      界面、权限、状态面板与诊断入口
  Diagnostic.java        分步自检
  ScreenService.java     前台服务、轮询循环、推屏
  Link.java              RFCOMM、帧编解码、分块重传
  Printer.java           Moonraker 取数
  Screen.java            160×128 绘制
  Weather.java           open-meteo 取数
  MediaListenerService.java  媒体会话监听
  Store.java             本机配置
  WaveView.java          传输波形
build.sh                 不依赖 Gradle 的构建脚本
```

改完重新编译：

```bash
ANDROID_SDK=/opt/android-sdk ./build.sh
```

需要 JDK 17、android-34 平台、build-tools 34.0.0。脚本会自己生成签名密钥 `minitoo.jks`。
