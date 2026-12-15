/**
 * 扫码服务：统一封装 Capacitor BarcodeScanner 和键盘输入。
 * 
 * 三种输入方式：
 * 1. 扫码枪：键盘输入 + 回车（自动识别）
 * 2. 相机扫码：Capacitor BarcodeScanner（原生 App）
 * 3. 手动输入：货号 + 颜色 + 尺码（兜底）
 */

import { Capacitor } from '@capacitor/core';

let scannerAvailable = false;

export const scanner = {
  async init() {
    if (!Capacitor.isNativePlatform()) {
      scannerAvailable = false;
      return;
    }
    
    try {
      const { BarcodeScanner } = await import('@capacitor/barcode-scanner');
      const result = await BarcodeScanner.checkPermissions();
      scannerAvailable = result.camera === 'granted';
      
      if (!scannerAvailable && result.camera === 'prompt') {
        const request = await BarcodeScanner.requestPermissions();
        scannerAvailable = request.camera === 'granted';
      }
      
      console.log('[scanner] Available:', scannerAvailable);
    } catch (e) {
      console.warn('[scanner] Init failed:', e);
      scannerAvailable = false;
    }
  },

  isAvailable() {
    return scannerAvailable;
  },

  /**
   * 打开相机扫码。返回条码内容，用户取消返回 null。
   */
  async scan() {
    if (!scannerAvailable) {
      throw new Error('相机扫码不可用，请使用扫码枪或手动输入');
    }
    
    const { BarcodeScanner } = await import('@capacitor/barcode-scanner');
    const result = await BarcodeScanner.scan({
      // 支持的条码格式：EAN-13, Code128, QR Code, DataMatrix
      showTorchButton: true,
      showZoomControls: true,
    });
    
    if (result.scanResult?.text) {
      return {
        barcode: result.scanResult.text,
        format: result.scanResult.format,
      };
    }
    
    return null; // 用户取消
  },

  /**
   * 监听键盘输入（扫码枪模式）。
   * 扫码枪本质上是键盘，输入完条码后按回车。
   */
  onKeyboardScan(callback) {
    let buffer = '';
    let lastKeyTime = 0;
    const SCAN_INTERVAL = 100; // 扫码枪输入间隔通常 < 50ms
    const MIN_LENGTH = 6; // 最短条码长度
    
    const handler = (e) => {
      const now = Date.now();
      
      if (now - lastKeyTime > SCAN_INTERVAL * 3) {
        buffer = '';
      }
      
      if (e.key === 'Enter') {
        if (buffer.length >= MIN_LENGTH) {
          callback(buffer.trim());
        }
        buffer = '';
        e.preventDefault();
        return;
      }
      
      if (e.key.length === 1) {
        buffer += e.key;
      }
      
      lastKeyTime = now;
    };
    
    document.addEventListener('keydown', handler);
    return () => document.removeEventListener('keydown', handler);
  },
};