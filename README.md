# LiteAsk

LiteAsk 支持 **Android、macOS 和 Windows**。在书页或文档中选中单词、段落或代码，即可翻译或查看中文解释。桌面版使用 Tauri v2 和 Rust，安卓版使用 Android 原生控件。

## Android 平板与手机

**[下载安卓版 APK](https://github.com/DancingLi/LiteAsk/releases/download/android-v0.1.0/LiteAsk-android-0.1.0.apk)** · [版本与校验信息](https://github.com/DancingLi/LiteAsk/releases/tag/android-v0.1.0) · Android 6.0（API 23）及以上

1. 在平板上下载并打开 APK。若系统提示，请为打开安装包的浏览器或文件管理器允许此次安装。
2. 打开 LiteAsk，点「设置」。默认使用 OpenCode Go 和 `deepseek-v4.1-flash`，填写自己的 API 密钥后保存。也可换成其他兼容 OpenAI Chat Completions 的 HTTPS 服务地址、模型和对应密钥。
3. 在阅读器中长按选词，或拖动选区覆盖多行代码。在系统选词菜单或「更多」里点 **LiteAsk**，再点「翻译」或「解释」。关闭小窗就能回到原页。翻译会根据原文选择中文或英文，解释会用中文说明词义、用法或代码逻辑。

如果阅读器自定义了选词菜单，可以尝试「分享 → LiteAsk」，也可复制文字后打开 LiteAsk 手动粘贴。扫描件需要先识别成可选文字。阅读器可能限制传出的文字长度，发送前可在小窗核对原文和代码缩进。

| 在选词菜单中打开 LiteAsk | 在阅读小窗中选择翻译或解释 |
| --- | --- |
| ![从系统菜单发送多行代码](docs/android/selection.png) | ![保留缩进的原生小窗](docs/android/panel.png) |

安卓版声明了 `ACTION_PROCESS_TEXT` 和 `ACTION_SEND`，两者都接收 `text/plain`。只申请联网权限，无常驻服务、WebView、悬浮窗权限或后台剪贴板监听。仅点击「翻译」或「解释」才会向设置中的服务发送原文，使用服务可能产生费用。每次最多 16,000 个 UTF-16 代码单元，超限会提示精简。密钥用 Android Keystore 管理的密钥加密保存在本机，更换服务地址需重新输入。安装包不含 API 密钥或离线模型。

## 桌面版核心功能

1. **划词悬浮胶囊（鼠标松开自动弹出 / 一键随时开关）**
   - 拖选文字或双击/三击选词松开后，在光标附近自动弹出不抢焦点的轻量胶囊条：**翻译** | **解释** | **问 AI** | **复制**。
   - 偏好设置页顶部与系统托盘菜单均支持**一键即时开启/关闭划词悬浮条显示**。
   - **双通道原生取词（借鉴 CherryStudio 方案）**：
     - **macOS**：`CGEventTap` 监听 + `AXUIElement` 辅助功能优先零剪贴板取词 + 剪贴板完整备份/还原兜底（完美支持 Chrome / Electron / PDF）。
     - **Windows**：`WH_MOUSE_LL` 监听 + `IUIAutomation TextPattern` 优先取词 + `Ctrl+C` 剪贴板备份/还原兜底 + `WS_EX_NOACTIVATE` 不抢焦点浮窗。
2. **自定义模型供应商 & 任意模型 ID**
   - 内置 **OpenCode Go**（默认 `deepseek-v4.1-flash`，支持一键从本机 `~/.local/share/opencode/auth.json` 导入 Key）。
   - 支持**添加任意自定义 OpenAI 兼容供应商**（自定义名称、Base URL、API Key、模型 ID），内置 DeepSeek 官方、OpenAI、OpenRouter、硅基流动、本地 Ollama 快捷模板，支持实时拉取接口模型列表与一键连通性测试。
3. **按场景自定义模型思考强度（Reasoning Effort）**
   - **划词翻译**：默认关闭思考（`none`），直出译文、极速响应。
   - **划词解释** & **桌面弹窗助手**：可在设置页按场景自由配置思考强度（`关闭 / 极简 / 低 / 中 / 高 / 最高 / 默认`），浮窗顶部也支持随时临时切换。
4. **全局快捷键桌面弹窗助手（豆包 / Spotlight 风格）**
   - 默认快捷键 `Option+Space`（macOS）/ `Alt+Space`（Windows），可在设置中自定义录制，支持多轮追问与 Markdown 渲染。
5. **内置 GitHub Releases 自动更新**
   - 基于 Tauri v2 Updater 签名校验机制，启动自动静默检查更新，也可在设置页或托盘菜单点击「检查更新」一键下载并重启升级。

## Android 构建与测试

使用 JDK 17、Python 3.10+，以及 Android SDK 的 `platforms;android-34` 和 `build-tools;34.0.0`。设置 `JAVA_HOME`、`ANDROID_HOME`，在仓库根目录运行以下命令。

```sh
python android/tests/run.py
python android/build.py --test
```

第一条命令在 JVM 上测试选词、请求、取消、流式响应和设置。首次运行会从 Maven Central 下载并校验仅测试使用的 `org.json`。第二条命令使用 Android SDK 直接构建，自动验证签名、对齐、划词清单、DEX 和体积，输出到 `android/build/`。测试包使用独立的包名 `com.liteask.android.test` 和本地测试证书。

正式包使用 `com.liteask.android`。维护者可运行 `python android/build.py --keystore /path/to/release.p12 --alias liteask`，按提示输入密码或通过 `LITEASK_STORE_PASS` 提供。更新时使用原签名证书并递增清单中的 `versionCode`。签名文件和密码应保存在仓库外。Android 发布使用 `android-v*` 标签，发布时保留桌面版的 GitHub Latest 指向，供桌面客户端查询更新。

## 桌面版本地开发与发版

```bash
npm install
npm run tauri:dev      # 本地开发调试
npm run tauri:build    # 打包正式版
```

### 发布新版本（自动触发 macOS + Windows 双端构建与热更新）
1. 同步更新 `package.json`、`src-tauri/Cargo.toml`、`src-tauri/tauri.conf.json` 的 `version`。
2. 推送版本 Tag：
   ```bash
   git tag v0.2.1 && git push origin v0.2.1
   ```
3. GitHub Actions 将自动编译、签名并发布 macOS（Apple Silicon + Intel）和 Windows 安装包及 `latest.json`，所有已安装客户端即可一键自动更新。
