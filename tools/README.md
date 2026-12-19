# 模拟器界面测试

在 Android 测试模拟器中安装[简隐输入法调试包](../README.md#从源码构建)，将简隐设为当前输入法，开启「隐私模式」。使用竖屏 720 × 1520、320 dpi、默认系统字号和三键导航。

在项目根目录运行脚本。请先确认 `adb` 可用，用 `adb devices` 查看模拟器序列号，并将下方的 `emulator-5584` 换成实际值。

## 连续按键与手势

中英文均选择全键盘，键盘高度设为 200 dp，候选字号设为 21 dp。回到设置页顶部，点空白的「试打」框，保持中文键盘展开。

```sh
python tools/check_key_rollover.py --serial emulator-5584
```

## 候选字号

此脚本需要 Python 的 Pillow 库。选择「经典蓝」皮肤和「86 五笔」布局，保持中文模式，键盘高度设为 200 或 230 dp。回到设置页顶部，清空「试打」框并收起键盘。

```sh
python tools/check_candidate_sizes.py --serial emulator-5584
```

截图保存在 `build/acceptance/candidate-sizes/`。
