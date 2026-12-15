import type { CapacitorConfig } from '@capacitor/cli';

const config: CapacitorConfig = {
  appId: 'com.yilian.clothing',
  appName: '衣恋扫码',
  webDir: 'dist',
  server: {
    // 开发时指向本地后端，生产时指向部署地址
    // 生产构建时删除此配置，使用本地资源
    androidScheme: 'https',
  },
  plugins: {
    BarcodeScanner: {
      // Android ZXing 配置：支持无 Google Play 服务设备
      android: {
        // 使用 ZXing 作为备用扫码引擎
      },
    },
  },
};

export default config;