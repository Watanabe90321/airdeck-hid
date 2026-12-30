# Bluetooth HID reports · 蓝牙 HID 报告

Payload sizes exclude the report ID. 下表的字节数不含报告 ID。

| ID | Function | Input | Output | Payload |
| --- | --- | ---: | ---: | --- |
| 1 | Keyboard · 键盘 | 8 B | 1 B | Modifier mask, reserved byte, six key slots. Host LED feedback. |
| 2 | Mouse · 鼠标 | 5 B | — | Five button bits, relative X/Y, vertical wheel and horizontal pan. |
| 3 | Consumer control · 媒体 | 2 B | — | 16-bit consumer usage. |
| 4 | Pen · 手写笔 | 9 B | — | Tip, barrel, eraser, invert and in-range flags, X/Y from 0 to 32767, pressure from 0 to 4095 and tilt from −90° to +90°. |

Samsung devices advertise IDs 1–4. Other Android devices advertise IDs 1–3. Brand detection does not establish hardware pen support.

## Galaxy Note20 Ultra / Windows

On the SM-N9860 test device, registration succeeded with a 268-byte descriptor but Windows could not discover service 0x1124. Removing redundant HID global items brought the descriptor to 246 bytes. Windows could then discover the service. Removing the stale pairing and pairing again enabled all four device classes.

这次测试中，手机注册成功后，电脑仍可能查不到 HID 服务。描述符精简到 246 字节后，Windows 能发现该服务。两端移除旧配对并重配后，四类设备都可识别。246 字节是本机回归测试的基准，不代表所有设备的统一上限。

[Descriptor](../app/src/main/java/com/airdeck/hid/hid/HidDescriptor.kt) · [Report builders](../app/src/main/java/com/airdeck/hid/hid/HidReportBuilder.kt) · [Regression tests](../app/src/test/java/com/airdeck/hid/DescriptorCompatibilityTest.kt)
