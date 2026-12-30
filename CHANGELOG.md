# Changelog · 更新日志

## v1.0.0-beta.1 · Pre-release

### 界面 / Interface

- 默认跟随系统语言。可在 **设置 → 应用语言** 中选择简体中文、繁體中文、English、日本語或 한국어。 / AirDeck follows the system language by default. In **Settings → App language**, choose Simplified Chinese, Traditional Chinese, English, Japanese or Korean.

### 输入 / Input

- 三星设备增加 S Pen 数位板模式，提供悬停、压力与倾斜上报、侧键映射、单列绘画快捷栏和渐淡笔迹。 / S Pen mode for Samsung devices with hover, pressure and tilt reports, pen-button mapping, drawing shortcuts and fading local trails.
- 提供触控板、75% 键盘与左右可换的分屏布局。 / Trackpad, 75% keyboard and split mode with reversible placement.
- 快捷文本按字符提交。连接改变、应用暂停或报告提交失败时停止后续字符。 / Quick Text stops on session changes, pause or report submission failure.

### 蓝牙 / Bluetooth

- 精简复合 HID 描述符，修复测试机在 Windows 上无法发现 HID 服务的问题。 / Compact descriptor restores HID service discovery on the tested Galaxy and Windows pairing.
- 合并重复连接请求，增加取消、超时和连接失败提示。 / Duplicate request suppression, cancellation, timeouts and clearer connection errors.

### 界面 / Interface

- 黑白灰界面，仅用绿色标识已连接状态。横屏键盘利用挖孔侧空间，键标避让摄像头。 / Monochrome controls with a green connection dot and cutout-aware keyboard labels.
- 设置在当前窗口内打开，减少手势导航条闪现。 / Settings open in the current window to reduce navigation bar flashes.
