import { ref } from 'vue'
import { api, apiOrigin, BizError, session } from './api'

export const queueVersion = ref(0)
let database
let flushing = false

export function orderScope() {
  const user = session.user
  return user && session.token ? JSON.stringify([apiOrigin || location.origin, user.shopId, user.id]) : null
}

function open() {
  if (!database) database = new Promise((resolve, reject) => {
    const req = indexedDB.open('clothing-orders', 1)
    req.onupgradeneeded = () => req.result.createObjectStore('orders', { keyPath: 'id' }).createIndex('scope', 'scope')
    req.onsuccess = () => resolve(req.result)
    req.onerror = () => reject(req.error)
  }).catch((e) => { database = null; throw e })
  return database
}

async function transaction(mode, action) {
  const db = await open()
  return new Promise((resolve, reject) => {
    const tx = db.transaction('orders', mode)
    const request = action(tx.objectStore('orders'))
    tx.oncomplete = () => resolve(request?.result)
    tx.onabort = tx.onerror = () => reject(tx.error || new Error('本地存储写入失败'))
  })
}

export function newOrderId() {
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 15) | 64
  bytes[8] = (bytes[8] & 63) | 128
  const hex = [...bytes].map((b) => b.toString(16).padStart(2, '0')).join('')
  return hex.replace(/^(........)(....)(....)(....)/, '$1-$2-$3-$4-')
}

export async function enqueue(kind, body) {
  const scope = orderScope()
  if (!scope) throw new Error('请重新登录后保存单据')
  const id = newOrderId()
  await transaction('readwrite', (store) => store.add({
    id, scope, kind, body: { ...body, requestId: id }, at: Date.now(), state: 'pending',
  }))
  queueVersion.value++
  return id
}

export async function orders(scope = orderScope()) {
  if (!scope) return []
  const result = await transaction('readonly', (store) => store.index('scope').getAll(scope))
  return result.sort((a, b) => a.at - b.at)
}

async function edit(id, scope, action) {
  await transaction('readwrite', (store) => {
    const get = store.get(id)
    get.onsuccess = () => {
      const row = get.result
      if (row?.scope !== scope) return
      const revised = action(row)
      if (revised === null) store.delete(id)
      else if (revised) store.put(revised)
    }
  })
  queueVersion.value++
}

export async function retry(id, scope = orderScope()) {
  await edit(id, scope, (row) => row.state === 'conflict' ? { ...row, state: 'pending' } : undefined)
  return flush()
}

export async function removeConflict(id, scope = orderScope()) {
  return edit(id, scope, (row) => row.state === 'conflict' ? null : undefined)
}

export async function flush() {
  if (flushing || !navigator.onLine) return
  const scope = orderScope()
  if (!scope) return
  flushing = true
  try {
    for (const row of await orders(scope)) {
      if (scope !== orderScope()) break
      if (row.state !== 'pending') continue
      let response
      try {
        response = await api.submitOrder(row.kind, row.body)
      } catch (e) {
        // 断网、会话变化及 5xx 的入账状态未知，保留原始命令和幂等键。
        if (!(e instanceof BizError) || e.code === 401 || e.code === 429 || e.code >= 5000
            || (e.code >= 500 && e.code < 600)) break
        let reason = e.message
        if (e.code === 1001) {
          const d = e.data || {}
          reason = `${d.spuNo || ''} ${d.color || ''}/${d.size || ''} 只剩 ${d.remainQty ?? 0} 件，未入账`
        }
        await edit(row.id, scope, (current) => ({ ...current, state: 'conflict', reason }))
        continue
      }
      if (!response?.orderNo) break
      // 不保留已入账单据的客户信息和成本，界面仅显示单号。
      await edit(row.id, scope, (current) => ({
        id: row.id, scope, kind: row.kind, at: row.at, state: 'done',
        orderNo: response.orderNo, body: { warehouseId: current.body.warehouseId },
      }))
    }
    // 单据回执只保留最近 20 个；待同步和冲突从不自动清除。
    const done = (await orders(scope)).filter((row) => row.state === 'done')
    for (const row of done.slice(0, Math.max(0, done.length - 20))) {
      await edit(row.id, scope, () => null)
    }
  } finally {
    flushing = false
  }
}
