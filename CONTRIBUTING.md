# Contributing · 参与项目

Issues and pull requests are welcome in English or Chinese. 欢迎使用中文或英文反馈问题、提交改进。

## Compatibility reports · 兼容性反馈

Please include the Galaxy model, Android and One UI versions, AirDeck build, host OS and the input mode. For pen issues, include the drawing app, the selected brush and whether the on-device pressure indicator changes.

反馈时请区分配对、HID 连接和输入三个阶段。若使用 S Pen，请说明笔尖悬停、落笔压感、倾斜和侧键分别是否正常。提交截图或日志前请遮挡设备名称、蓝牙地址、配对码与剪贴板内容。

Remove device names, Bluetooth addresses, pairing codes and clipboard contents from screenshots and logs. Do not post private input or sensitive logs in a public issue.

## Pull requests · 代码贡献

Keep each change focused and explain how you tested it. 请说明复现步骤、改动范围与测试设备。改动报告描述符时，请同时检查三星与非三星两种报告组合，并验证 Windows 服务发现和重连。

~~~sh
./gradlew testDebugUnitTest lintDebug assembleDebug
~~~

Keep local SDK paths, signing keys, credentials and generated APKs out of commits. Do not include private device information in test fixtures.
