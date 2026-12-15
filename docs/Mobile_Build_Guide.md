# Android / iOS 构建

原生包内置 Web 页面。API 地址必须是可信 HTTPS 源（仅协议、域名和可选端口）。后端 CORS 默认包含 Android/iOS Capacitor 本地来源；浏览器版继续走同源代理。

~~~sh
cd frontend
npm ci
VITE_API_BASE=https://inventory.example.com npm run cap:sync
~~~

- Android：用 Android Studio 打开 frontend/android，依据 android/variables.gradle 安装对应 Android SDK，使用 Java 21，实机验证后生成签名包。扫码采用 ZXing。
- iOS：在 macOS 用 Xcode 打开 frontend/ios/App/App.xcodeproj，配置签名团队和设备。SPM 本地依赖链接由 cap sync 生成。
- 浏览器端支持键盘式扫码枪（设置扫描后发送回车）或手输；相机按钮只在原生构建显示。待同步单保存在 WebView 的 IndexedDB，卸载或清除应用数据会清除本机未补传单据。
