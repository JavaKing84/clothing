/**
 * 原生端离线存储适配器。
 * 
 * 在 Capacitor 环境下使用 capacitor-community/sqlite 持久化离线队列，
 * 在浏览器环境下回退到 localStorage（Dexie/IndexedDB 适配层）。
 * 
 * 关键要求：原生 App 必须有持久化队列，不能仅靠内存或 localStorage。
 */

import { Capacitor } from '@capacitor/core';

const DB_NAME = 'yilian_offline';
const TABLE_NAME = 'offline_queue';
const SEQ_KEY = 'yl.offline.seq';
const DEVICE_KEY = 'yl.device.id';

let db = null;
let useNative = false;

// 浏览器端 localStorage 回退
const LS_KEY = 'yl.offline.queue';

function readLocal() {
  try {
    return JSON.parse(localStorage.getItem(LS_KEY) || '[]');
  } catch {
    return [];
  }
}

function writeLocal(list) {
  localStorage.setItem(LS_KEY, JSON.stringify(list));
}

async function initDb() {
  if (!Capacitor.isNativePlatform()) {
    useNative = false;
    return;
  }
  
  try {
    const SQLite = await import('@capacitor-community/sqlite');
    const sqliteDB = SQLite.CapacitorSQLite;
    
    db = await sqliteDB.createConnection({
      database: DB_NAME,
      mode: 'no-encryption',
      version: 1,
    });
    
    await db.open();
    await db.execute(`CREATE TABLE IF NOT EXISTS ${TABLE_NAME} (
      client_token TEXT PRIMARY KEY,
      device_seq INTEGER NOT NULL,
      barcode TEXT NOT NULL,
      quantity INTEGER NOT NULL DEFAULT 1,
      scan_type INTEGER NOT NULL DEFAULT 1,
      warehouse_id INTEGER NOT NULL DEFAULT 1,
      created_at TEXT NOT NULL DEFAULT (datetime('now')),
      synced INTEGER NOT NULL DEFAULT 0
    )`);
    
    useNative = true;
    console.log('[native-offline] SQLite initialized');
  } catch (e) {
    console.warn('[native-offline] SQLite init failed, falling back to localStorage:', e);
    useNative = false;
  }
}

export const nativeOffline = {
  async init() {
    await initDb();
  },

  deviceId() {
    let d = localStorage.getItem(DEVICE_KEY);
    if (!d) {
      d = 'APP-' + Math.random().toString(36).slice(2, 10).toUpperCase();
      localStorage.setItem(DEVICE_KEY, d);
    }
    return d;
  },

  async size() {
    if (useNative && db) {
      const result = await db.query(`SELECT COUNT(*) as cnt FROM ${TABLE_NAME} WHERE synced = 0`);
      return result.values[0]?.cnt || 0;
    }
    return readLocal().length;
  },

  async list() {
    if (useNative && db) {
      const result = await db.query(`SELECT * FROM ${TABLE_NAME} WHERE synced = 0 ORDER BY device_seq ASC`);
      return result.values || [];
    }
    return readLocal();
  },

  async push(item) {
    const seq = Number(localStorage.getItem(SEQ_KEY) || '0') + 1;
    localStorage.setItem(SEQ_KEY, String(seq));
    
    const entry = {
      clientToken: 'c-' + Math.random().toString(36).slice(2, 12),
      deviceSeq: seq,
      barcode: item.barcode,
      quantity: item.quantity || 1,
      scanType: item.scanType ?? 1,
      warehouseId: item.warehouseId || 1,
      createdAt: new Date().toISOString(),
      synced: 0,
    };

    if (useNative && db) {
      await db.execute(
        `INSERT INTO ${TABLE_NAME} (client_token, device_seq, barcode, quantity, scan_type, warehouse_id, created_at)
         VALUES (?, ?, ?, ?, ?, ?, ?)`,
        [entry.clientToken, entry.deviceSeq, entry.barcode, entry.quantity, entry.scanType, entry.warehouseId, entry.createdAt]
      );
    } else {
      const q = readLocal();
      q.push(entry);
      writeLocal(q);
    }
    
    return await this.size();
  },

  async markSynced(clientTokens) {
    if (useNative && db) {
      const placeholders = clientTokens.map(() => '?').join(',');
      await db.execute(
        `UPDATE ${TABLE_NAME} SET synced = 1 WHERE client_token IN (${placeholders})`,
        clientTokens
      );
    } else {
      const settled = new Set(clientTokens);
      writeLocal(readLocal().filter(i => !settled.has(i.clientToken)));
    }
  },

  async clear() {
    if (useNative && db) {
      await db.execute(`DELETE FROM ${TABLE_NAME}`);
    } else {
      writeLocal([]);
    }
  },

  /**
   * 补传：整批提交，服务端逐条裁决。
   * 只清掉被服务端明确裁决过的条目；其余留着下次再传。
   */
  async flush(syncBatch, warehouseId) {
    const items = await this.list();
    if (!items.length) return { sent: 0, accepted: 0, results: [] };

    const batchNo = 'B-' + Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 6);
    const data = await syncBatch({ 
      batchNo, 
      deviceId: this.deviceId(), 
      warehouseId, 
      items: items.map(i => ({
        clientToken: i.client_token || i.clientToken,
        deviceSeq: i.device_seq || i.deviceSeq,
        barcode: i.barcode,
        scanType: i.scan_type || i.scanType,
        quantity: i.quantity,
      }))
    });
    
    const results = data.items || [];
    const accepted = results.filter(r => r.result === 'ACCEPTED' || r.result === 'DUPLICATED').length;
    const settledTokens = results.map(r => r.clientToken);
    
    await this.markSynced(settledTokens);
    
    return { sent: items.length, accepted, results };
  },
};