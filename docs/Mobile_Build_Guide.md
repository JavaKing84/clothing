# 衣恋女装 · 扫码出入库系统 — 手机 App 构建指南

## 概述

本项目使用 [Capacitor](https://capacitorjs.com/) 将 Vue 3 SPA 打包为原生 Android 和 iOS 应用。
原生端提供：
- **相机扫码**：`@capacitor/barcode-scanner`（支持 EAN-13、Code128、QR Code、DataMatrix）
- **持久化离线队列**：`capacitor-community/sqlite`（不依赖 localStorage，重启不丢数据）
- **扫码枪兼容**：键盘输入模式，回车触发，支持手动货号和数量输入

## 前置条件

### Android
- Node.js ≥ 18
- Android Studio（含 Android SDK 34+）
- Java 17+（Gradle 要求）
- 真机或模拟器（Android 8.0+）

### iOS
- Node.js ≥ 18
- Xcode 15+（仅 macOS）
- CocoaPods
- Apple Developer 账号（真机调试需要）
- iOS 14+ 设备或模拟器

## 快速开始

### 1. 安装依赖

```bash
cd frontend
npm install
```

### 2. 构建 Web 资源

```bash
npm run build
```

### 3. 同步到原生平台

```bash
npx cap sync
```

### 4. 打开 Android Studio / Xcode

```bash
# Android
npx cap open android

# iOS（仅 macOS）
npx cap open ios
```

### 5. 运行

#### Android
- 在 Android Studio 中点击 Run ▶
- 或命令行：`npx cap run android`

#### iOS
- 在 Xcode 中选择签名团队和 Bundle ID
- 点击 Run ▶
- 或命令行：`npx cap run ios`

## 扫码配置

### 支持的条码格式
- EAN-13（服装吊牌最常见）
- Code128
- QR Code
- DataMatrix
- Code39、Code93、UPC-A、UPC-E、ITF、Codabar

### Android 无 Google Play 服务设备
本系统使用 ZXing 作为备用扫码引擎，**不依赖 Google Play 服务**。
在 `capacitor.config.ts` 中已配置：

```typescript
plugins: {
  BarcodeScanner: {
    android: {
      // ZXing 作为备用引擎
    },
  },
},
```

### 相机权限
- 首次扫码时会请求相机权限
- 用户拒绝后，系统自动回退到**手动输入模式**
- 手动输入支持：条码、货号、数量

### 扫码枪模式
扫码枪本质是键盘设备：
1. 光标定位到输入框
2. 扫码枪自动输入条码
3. 末尾自动发送回车键
4. 系统自动识别并处理

无需额外配置，只要输入框获得焦点即可。

## 离线存储

### 原生端（SQLite）
- 使用 `capacitor-community/sqlite` 持久化
- 数据存储在应用私有目录，重启不丢失
- 表结构：`offline_queue`（client_token, device_seq, barcode, quantity, scan_type, warehouse_id, created_at, synced）

### 浏览器端（localStorage 回退）
- 自动检测平台，非原生环境使用 localStorage
- 功能完全一致，但清除浏览器数据会丢失队列

## 构建发布

### Android APK / AAB

```bash
# 构建 Web 资源
npm run build

# 同步到原生
npx cap sync android

# 生成 APK（调试）
cd android
./gradlew assembleDebug

# 生成 AAB（发布到 Google Play）
./gradlew bundleRelease
```

输出路径：
- APK: `android/app/build/outputs/apk/debug/app-debug.apk`
- AAB: `android/app/build/outputs/bundle/release/app-release.aab`

### iOS IPA

```bash
# 构建 Web 资源
npm run build

# 同步到原生
npx cap sync ios

# 在 Xcode 中 Archive
# Product → Archive → Distribute App
```

或使用 `fastlane`：

```bash
cd ios/App
fastlane beta        # TestFlight
fastlane release     # App Store
```

## 环境变量

生产环境需要配置后端 API 地址：

```bash
# 构建时指定后端地址
VITE_API_BASE=https://api.your-domain.com npm run build
npx cap sync
```

或在 `capacitor.config.ts` 中配置 `server.url`（不推荐，更新需重新提交审核）。

## 故障排查

### 扫码无反应
1. 检查相机权限是否已授予
2. 确认条码格式在支持列表中
3. 尝试手动输入条码测试网络连通性

### 离线队列丢失
1. 确认使用的是原生端（SQLite），不是浏览器（localStorage）
2. 检查应用是否有存储权限
3. 避免在同步完成前清除应用数据

### 构建失败
1. 确认 Node.js 版本 ≥ 18
2. 确认 Android SDK / Xcode 版本符合要求
3. 运行 `npx cap doctor` 诊断环境问题

## 真机验收清单

- [ ] 相机扫码：EAN-13 吊牌码能正确识别
- [ ] 扫码枪：键盘输入 + 回车能触发加购
- [ ] 手动输入：无码时可手输货号 + 颜色 + 尺码
- [ ] 离线扫码：断网后扫码入队，联网后补传成功
- [ ] 重启恢复：关闭 App 后重新打开，离线队列仍在
- [ ] 并发操作：两台设备同时扫码，库存不超卖
- [ ] 权限隔离：店员账号看不到进价和毛利
- [ ] 断网重连：WiFi 断开后自动进入离线模式，恢复后自动同步