# DroidLink 项目封存总结与交接文档 (Handoff Summary)

> **封存时间**：2026-12-03  
> **目标设备**：Realme 7 Pro（realme UI / ColorOS 系统，分辨率 `1080x2400`）  
> **Android 配置**：`applicationId = "com.aistudio.droidlink.qrxvkp"`、`namespace = "com.example.droidlink"`、`minSdk = 24`、`compileSdk = 36`

---

## 1. 项目现状总览

DroidLink 是一个基于 **Android (Kotlin + Jetpack Compose) + WebRTC + GitHub Pages (`web-viewer`)** 的点对点远程投屏与远控应用。

### 已完成并验证可用的能力
1. **跨端 WebRTC 视频投屏（可用）**：
   - 被控端通过 `MediaProjection` + `ScreenCapturerAndroid` 采集屏幕并通过 WebRTC 推送视频流。
   - 支持 **GitHub Pages 静态网页端**（`web-viewer/index.html` + `.github/workflows/deploy-pages.yml`）与 **Android 控制端**（`ViewerScreen`）观看画面，已修复画面裁剪与断开重连卡在 `connecting` 的问题（修复了远端 ICE Candidate 队列与重连状态重置）。
2. **双信令架构**：
   - **Firebase Cloud（Firestore）**：内置无服务器跨网信令（`rooms/{roomId}` + `candidates`），需 Google 登录。
   - **Custom WS（WebSocket）**：支持自定义 `ws://` / `wss://` 信令地址，底层不依赖 Google 账号。
3. **WebRTC DataChannel 控制通道（通信正常）**：
   - 控制端（网页 / Android）与被控端之间的 `control` DataChannel 已打通，`ByteBuffer.allocateDirect` 收发与 `ping/pong` 自检均正常。
4. **全局导航控制（可用）**：
   - `Back` / `Home` 等通过 `AccessibilityService.performGlobalAction` 下发的动作在 Realme 7 Pro 上可以正常生效。
5. **调试诊断体系**：
   - App 内置 `DebugConsoleCard`（80 条滚动日志）与 `Test OS Touch` / `Test Shizuku Touch` 自检按钮；网页端也有 `Debug Console`、`Ping Host` 与 `Test Center Tap`。
6. **权限与 Shizuku 框架（代码已编译通过）**：
   - 已集成 `dev.rikka.shizuku:api` & `provider` (`13.1.5`)、`IShizukuControlService.aidl`、`ShizukuShellService`（`uid=2000` 注入 `MotionEvent` / `KeyEvent` + `input` 命令兜底）及 `ShizukuControlManager`。
   - 已添加 `SYSTEM_ALERT_WINDOW`（悬浮窗权限）、电池优化豁免状态检测及 ColorOS 应用详情页快捷跳转。

---

## 2. 当前代码结构索引

### Android 端 (`/app/src/main/`)
- **入口与鉴权**
  - `java/com/example/droidlink/MainActivity.kt`：主 Activity（`enableEdgeToEdge()`）。
  - `java/com/example/droidlink/auth/GoogleAuthHelper.kt`：Jetpack `CredentialManager` + Google Sign-In。
  - `java/com/example/droidlink/ui/AuthScreen.kt`：登录页（当前拦截在主界面之前）。
- **信令与状态**
  - `java/com/example/droidlink/data/SignalingModels.kt`：信令模式、连接阶段枚举、指令模型。
  - `java/com/example/droidlink/data/FirestoreSignalingRepository.kt`：Firebase Firestore 房间与 ICE 读写。
  - `java/com/example/droidlink/data/FirestoreErrorHandler.kt`：Firestore 异常结构化处理。
  - `java/com/example/droidlink/data/DroidLinkRepository.kt`：全局运行状态、兼容模式开关、调试日志环缓冲区。
- **投屏与控制服务**
  - `java/com/example/droidlink/service/ScreenShareService.kt`：`MediaProjection` 前台服务、WebRTC Offer/ICE、DataChannel 命令分发（优先 Shizuku，兜底 Accessibility）。
  - `java/com/example/droidlink/service/RemoteControlAccessibilityService.kt`：无障碍手势执行（含 700ms callback 看门狗、`NodeClick` 节点兜底、全局按键与文本输入）。
  - `aidl/com/example/droidlink/IShizukuControlService.aidl`：Shizuku UserService AIDL 接口。
  - `java/com/example/droidlink/shizuku/ShizukuShellService.kt`：运行在 Shizuku shell 进程的输入注入实现。
  - `java/com/example/droidlink/shizuku/ShizukuControlManager.kt`：Shizuku 授权、UserService 绑定与命令调度。
  - `java/com/example/droidlink/webrtc/ViewerSessionManager.kt`：Android 端控制端 WebRTC 会话管理。
- **界面与配置**
  - `java/com/example/droidlink/ui/DroidLinkApp.kt`、`DroidLinkViewModel.kt`、`HostScreen.kt`、`ViewerScreen.kt`、`DebugConsoleCard.kt`
  - `AndroidManifest.xml`、`res/xml/accessibility_service_config.xml`、`res/values/strings.xml`
- **Firebase & 规则**
  - `/firestore.rules`、`/firebase-blueprint.json`、`/firebase.json`、`/firestore.test.js`

### Web 端 (`/web-viewer/`)
- `/web-viewer/index.html`：单文件 Web Viewer（支持 Firebase Cloud 与 Custom WS、自适应画面不裁切、触控映射、虚拟导航键、Debug Console）。
- `/.github/workflows/deploy-pages.yml`：GitHub Pages 自动部署工作流。

---

## 3. 核心卡点与未解决问题清单

### 问题 A：Realme 7 Pro（realme UI / ColorOS）拦截触控注入（最核心阻塞）
1. **无障碍 `dispatchGesture` 静默超时**：
   - **现象日志**：
     ```text
     [Accessibility] Self-test OS tap at (763, 1259) on 1080x2400
     [Accessibility] dispatchGesture accepted=true (Self-Test Tap (763, 1259))
     [Accessibility] TIMEOUT (858ms): no onCompleted/onCancelled for Self-Test Tap (763, 1259)
     ```
   - `dispatchGesture(...)` 返回 `true`，但系统既不触发 `onCompleted` 也不触发 `onCancelled`，页面上的 `Target (0)` 计数始终不涨。
   - **已做代码修正（待实机重点复测）**：最新代码已去除 `tapPath` 中的 `lineTo`、将 `startTime` 改为 `0L`、坐标严格整形为 `[0, w-1] x [0, h-1]`、移除 `setDisplayId`，并补齐了悬浮窗权限与电池优化/应用设置入口。
   - **已知系统层嫌疑点**：ColorOS / realme UI 对未开启「悬浮窗 + 后台弹出界面 + 允许自启动 + 电池无限制 + 最近任务加锁」或未在录屏活跃状态下的无障碍触控存在严格风控；此外同机对比时 **RustDesk 可正常点击**，说明系统并非完全封死 `dispatchGesture`，而是在权限清单、服务归属/保活或特定系统校验条件上存在差异。

2. **无障碍 `NodeClick` 节点点击兜底命中失败**：
   - **现象**：在 Compat Tap Mode 下，`Back`/`Home` 有效，但点击桌面图标或自检目标 `NodeClick miss at (763, 1259)`。
   - **原因定位与已做修复**：早期 `collectMatchingNodes` 在父节点 `!isVisibleToUser` 或 `!bounds.contains(x, y)` 时会直接剪枝跳过子树，且未兜底回退到 `rootInActiveWindow`；该剪枝逻辑已修改，但桌面启动器或部分自定义 View 仍可能不暴露可点击无障碍节点，无法替代真实坐标点击。

3. **Shizuku（`uid=2000` ADB Shell）方案在 Realme 设备受限**：
   - **现象**：用户反馈在 Realme 7 Pro 上「Shizuku ADB 受限，系统也一直不运行指令」。
   - **原因**：ColorOS / realme UI 默认会限制 ADB shell 进程调用 `INJECT_EVENTS` / `input tap`（通常需要在开发者选项中开启「禁止权限监控（Disable permission monitoring）」或额外的「USB 调试（安全设置）」，部分 ColorOS 版本甚至在无线调试下仍拒绝或需要重新授权），使用门槛高且不稳定。

### 问题 B：被控端免登录 Google 的需求（尚未改造）
- **现状**：`DroidLinkApp.kt` 在入口处强行判断 `Firebase.auth.currentUser == null` 并阻塞在 `AuthScreen`。
- **阻塞点**：
  - 当前 Firebase 后端仅开通了 Google Sign-In（未开通匿名登录，且项目规范禁止 `signInAnonymously()`），`firestore.rules` 强校验 `request.auth != null`。
  - 因此若继续走 `Firebase Cloud` 信令，无法跳过 Google 登录；但若走 `Custom WS` 模式，其实完全不需要 Google 账号——只需移除启动时的强登录拦截，仅在选择 `Firebase Cloud` 时要求登录即可。

---

## 4. 后续重启开发建议（供未来模型参考）

1. **优先对照 RustDesk 排查 ColorOS `dispatchGesture` 放行条件**（无需 Root/ADB 才是最优解）：
   - 验证已修改的 `MoveTo-only / startTime=0 / 整数坐标 / 无 setDisplayId` + 开启 ColorOS 全部 5 项权限（悬浮窗、后台弹出界面、自启动、完全后台行为、多任务加锁）+ **先开启 `ScreenShareService` 投屏后再发点击** 是否已解决超时。
   - 若仍超时，反编译/对照 RustDesk Android (`InputService.kt`、`accessibility_service_config.xml`、`AndroidManifest.xml` 中 `foregroundServiceType`、`isAccessibilityTool` / `accessibilityFlags` / `Notification` / `MediaProjection` 与无障碍服务的联动方式) 找出 ColorOS 白名单或服务绑定触发条件。
   - 排查 ColorOS 是否限制了「非系统/未上架应用」或需要引导用户开启「应用管理 → 允许受限制的设置（Android 13+）」或特定的无障碍服务声明。
2. **解耦 Google 登录与被控端启动**：
   - 若用户需要国内无 GMS 手机免登录使用：在 `DroidLinkApp` 解除入口硬拦截，支持未登录直接进入 `HostScreen` 使用 `Custom WS`，或引入无需 Google 账号的轻量自建 WebSocket / Cloudflare Workers / MQTT 信令。
3. **验证当前最新代码是否已经编译通过**：
   - 封存前最后一次 `compile_applet` 结果为 **Build succeeded**。
