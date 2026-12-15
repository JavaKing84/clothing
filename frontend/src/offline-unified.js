/**
 * 统一离线队列：浏览器用 localStorage，原生用 SQLite。
 * 对外暴露与 offline.js 相同的 API，但方法是 async 的。
 */
import { Capacitor } from '@capacitor/core';
import { nativeOffline } from './native-offline';
import { offline as browserOffline } from './offline';

const isNative = () => Capacitor.isNativePlatform();

export const offlineQueue = {
  deviceId() {
    return isNative() ? nativeOffline.deviceId() : browserOffline.deviceId();
  },

  async size() {
    return isNative() ? await nativeOffline.size() : browserOffline.size();
  },

  async list() {
    return isNative() ? await nativeOffline.list() : browserOffline.list();
  },

  async push(item) {
    if (isNative()) {
      return await nativeOffline.push(item);
    }
    return browserOffline.push(item);
  },

  async clear() {
    if (isNative()) {
      return await nativeOffline.clear();
    }
    browserOffline.clear();
  },

  async flush(syncBatch, warehouseId) {
    if (isNative()) {
      return await nativeOffline.flush(syncBatch, warehouseId);
    }
    return await browserOffline.flush(syncBatch, warehouseId);
  },
};