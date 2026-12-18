# Bodle 配音（安卓版）

输入文字，用内置克隆音色（Bodle、狗头、猛虎虎）离线生成配音，可播放、保存到下载文件夹、分享。

## 原理

- 模型：ZipVoice-Distill int8 ONNX（中英文零样本克隆）+ Vocos 24kHz 声码器，
  通过 sherpa-onnx 2.0.4 的安卓 AAR 在手机 CPU 上运行，完全离线、不上传任何数据。
- 参考音色：Bodle（本人录音截取的 8.45 秒）、狗头、猛虎虎；参考音频位于
  `app/src/main/assets/model/`，逐字稿写在 MainActivity 的 VOICES 列表里。
  狗头与猛虎虎均经授权使用。
- 长文案按句拆分逐句生成再拼接；高质量 = 8 步，快速 = 4 步；可调语速。
- 保存路径：`下载/Bodle配音/Bodle配音-时间.mp3`。
- 界面：深色卡片式 UI，底部苹果 Liquid Glass 液态玻璃导航（背景模糊+折射高光）（配音 / 音色 / 设置），设置里可切换浅色/深色、玻璃透明度与液态/毛玻璃质感。
- 自动更新：启动时检测 GitHub Releases 最新版本，也可点「检查更新」手动检测；发现新版后在 App 内下载 APK 并打开系统安装界面（Android 要求用户确认安装）。
- 仅 arm64-v8a（绝大多数安卓手机），最低 Android 8.0（API 26）。
- APK 约 200 MB，主要是模型文件（decoder 119 MB + vocoder 52 MB）。

## 构建

模型和 sherpa-onnx AAR 体积大，不进 git，构建前先下载：

```bash
./scripts/fetch-assets.sh   # 下载 ZipVoice 模型 + 声码器 + sherpa-onnx AAR
```

然后用 Android Studio 打开本目录构建，或命令行 `./gradlew assembleDebug`
（需要 JDK 17 + Android SDK 34）。`build.sh` 是作者本机环境的构建脚本，
依赖本地工具链，一般用不到。
debug 签名，可直接侧载安装；如需上架再换正式签名。
