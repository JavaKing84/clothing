import { Capacitor } from '@capacitor/core'
import { ref } from 'vue'

/**
 * 与后端交互的唯一出口。
 *
 * 三条约定，全站都靠它兜住：
 * 1) 后端统一返回 {code,msg,data,traceId}，code=0 才是成功——HTTP 200 不代表业务成功；
 * 2) 401 立刻清 token 回登录页，不要让用户在"点啥都没反应"的页面上耗着；
 * 3) 网络层失败（断网/超时）抛 OfflineError，收银台据此进离线队列— 这跟"业务报错"
 *    是两件完全不同的事，绝不能混成一个 toast。
 */

const TOKEN_KEY = 'yl.token'
const USER_KEY = 'yl.user'
const configuredApi = (import.meta.env.VITE_API_BASE || '').replace(/\/$/, '')
export const apiOrigin = Capacitor.isNativePlatform() ? configuredApi : ''
export const sessionVersion = ref(0)
function apiUrl(path) {
  if (Capacitor.isNativePlatform() && !/^https:\/\/[^/?#]+$/.test(apiOrigin)) {
    throw new BizError(400, '原生构建需配置 HTTPS 后端地址 VITE_API_BASE')
  }
  return apiOrigin + path
}

export class BizError extends Error {
  constructor(code, msg, data, traceId) {
    super(msg)
    this.code = code
    this.data = data
    this.traceId = traceId
  }
}

export class OfflineError extends Error {
  constructor(cause) {
    super('网络不可用')
    this.cause = cause
  }
}

export const session = {
  get token() {
    sessionVersion.value
    return localStorage.getItem(TOKEN_KEY) || ''
  },
  get user() {
    sessionVersion.value
    try {
      return JSON.parse(localStorage.getItem(USER_KEY) || 'null')
    } catch {
      return null
    }
  },
  save(token, user) {
    localStorage.setItem(TOKEN_KEY, token)
    localStorage.setItem(USER_KEY, JSON.stringify(user))
    sessionVersion.value++
  },
  clear() {
    localStorage.removeItem(TOKEN_KEY)
    localStorage.removeItem(USER_KEY)
    sessionVersion.value++
  },
  can(perm) {
    const perms = this.user?.permissions || []
    return perms.includes(perm)
  },
}

async function request(method, path, body, options = {}) {
  const url = apiUrl(path)
  const token = session.token
  let resp
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), options.timeout ?? 12000)
  try {
    resp = await fetch(url, {
      method,
      headers: {
        ...(body ? { 'Content-Type': 'application/json' } : {}),
        ...(token ? { Authorization: 'Bearer ' + token } : {}),
      },
      body: body ? JSON.stringify(body) : undefined,
      signal: controller.signal,
      cache: 'no-store',
    })
  } catch (e) {
    throw new OfflineError(e)
  } finally {
    clearTimeout(timer)
  }

  if (token && session.token !== token) throw new BizError(401, '当前登录已变更')
  if (resp.status === 401 && path !== '/api/v1/auth/login') {
    session.clear()
    if (location.hash !== '#/login') location.hash = '#/login'
    throw new BizError(401, '登录已过期，请重新登录', null, null)
  }

  let payload
  try {
    payload = await resp.json()
  } catch (e) {
    throw new BizError(resp.status, `服务异常（HTTP ${resp.status}）`, null, null)
  }
  if (payload.code !== 0) {
    throw new BizError(payload.code, payload.msg, payload.data, payload.traceId)
  }
  return payload.data
}

export const api = {
  get: (p, o) => request('GET', p, null, o),
  post: (p, b, o) => request('POST', p, b, o),
  put: (p, b, o) => request('PUT', p, b, o),

  // ---- 认证与微信 ----
  login: (phone, password) => request('POST', '/api/v1/auth/login', { phone, password }),
  me: () => request('GET', '/api/v1/auth/me'),
  warehouses: () => request('GET', '/api/v1/warehouses'),
  wechatConfig: () => request('GET', '/api/v1/auth/wechat/config'),
  wechatLogin: (code) => request('POST', '/api/v1/auth/wechat/login', { code }),
  wechatBind: (body) => request('POST', '/api/v1/auth/wechat/bind', body),
  wechatUnbind: () => request('POST', '/api/v1/wechat/unbind'),
  wechatJsSdk: (url) => request('GET', '/api/v1/wechat/jssdk?' + new URLSearchParams({ url })),

  // ---- 商品与库存 ----
  matrix: (warehouseId, filters = {}, options) => request('GET',
    '/api/v1/stock/matrix?' + new URLSearchParams({ warehouseId, ...filters }), null, options),
  alerts: (warehouseId) => request('GET', `/api/v1/stock/alerts?warehouseId=${warehouseId}`),
  skuStock: (skuId) => request('GET', `/api/v1/stock/sku/${skuId}`),
  meta: () => request('GET', '/api/v1/meta'),
  suppliers: () => request('GET', '/api/v1/catalog/suppliers'),
  products: (params = {}) => request('GET', '/api/v1/catalog/products?' + new URLSearchParams(params)),
  productDetail: (spuNo) => request('GET', '/api/v1/catalog/products/' + encodeURIComponent(spuNo)),
  updateProductPrice: (spuNo, body) => request('PUT', '/api/v1/catalog/products/' + encodeURIComponent(spuNo), body),
  getProductCover: (spuNo) => request('GET', `/api/v1/catalog/products/${encodeURIComponent(spuNo)}/cover`),
  saveProductCover: (spuNo, coverImage) =>
    request('PUT', `/api/v1/catalog/products/${encodeURIComponent(spuNo)}/cover`, { coverImage }),
  search: (keyword) => request('GET', '/api/v1/catalog/search?' + new URLSearchParams({ keyword })),
  submitOrder: (kind, body) => request('POST', '/api/v1/order-commands/' + kind, body),
  resolve: (barcode, warehouseId) =>
    request('GET', '/api/v1/catalog/resolve?' + new URLSearchParams({ barcode, warehouseId }),
      null, { timeout: 3500 }),

  // ---- 单据查询与打印 ----
  saleOrders: (date, warehouseId) => {
    const p = {}
    if (date) p.date = date
    if (warehouseId) p.warehouseId = warehouseId
    return request('GET', '/api/v1/sales/orders?' + new URLSearchParams(p))
  },
  saleReceipt: (orderNo) => request('GET', `/api/v1/sales/orders/${encodeURIComponent(orderNo)}/receipt`),
  inboundOrders: (page = 1, size = 20, warehouseId) => {
    const p = { page, size }
    if (warehouseId) p.warehouseId = warehouseId
    return request('GET', '/api/v1/inbound/orders?' + new URLSearchParams(p))
  },
  inboundDetail: (orderNo) => request('GET', `/api/v1/inbound/orders/${encodeURIComponent(orderNo)}`),

  // ---- 盘点、挂账、退换货与调拨 ----
  listStocktakes: (warehouseId) => request('GET', '/api/v1/stocktakes?' + new URLSearchParams(warehouseId ? { warehouseId } : {})),
  createStocktake: (warehouseId) => request('POST', '/api/v1/stocktakes', { warehouseId }),
  stocktakeDetail: (taskNo) => request('GET', `/api/v1/stocktakes/${encodeURIComponent(taskNo)}`),
  stocktakeScan: (taskNo, body) => request('POST', `/api/v1/stocktakes/${encodeURIComponent(taskNo)}/scan`, body),
  stocktakeDiff: (taskNo) => request('GET', `/api/v1/stocktakes/${encodeURIComponent(taskNo)}/diff`),
  stocktakeFinish: (taskNo) => request('POST', `/api/v1/stocktakes/${encodeURIComponent(taskNo)}/finish`),
  listLoss: (status = '') => request('GET', '/api/v1/loss-cases?' + new URLSearchParams(status ? { status } : {})),
  openLoss: (body) => request('POST', '/api/v1/loss-cases', body),
  closeLoss: (caseNo, deduct = true) => request('POST', `/api/v1/loss-cases/${encodeURIComponent(caseNo)}/close?deduct=${deduct}`),
  listReturns: (page = 1, size = 30) => request('GET', `/api/v1/returns?page=${page}&size=${size}`),
  createReturn: (body) => request('POST', '/api/v1/returns', body),
  listTransfers: (page = 1, size = 30) => request('GET', `/api/v1/transfers?page=${page}&size=${size}`),
  createTransfer: (body) => request('POST', '/api/v1/transfers', body),

  // ---- 报表、流水与员工管理 ----
  byClerk: (warehouseId, params = {}) =>
    request('GET', '/api/v1/reports/by-clerk?' + new URLSearchParams({ warehouseId, ...params })),
  bySupplier: (warehouseId, params = {}) =>
    request('GET', '/api/v1/reports/by-supplier?' + new URLSearchParams({ warehouseId, ...params })),
  overview: (warehouseId) => request('GET', `/api/v1/reports/overview?warehouseId=${warehouseId}`),
  profit: (warehouseId, params = {}) =>
    request('GET', '/api/v1/reports/profit?' + new URLSearchParams({ warehouseId, ...params })),
  ranking: (warehouseId, dim = 'qty', params = {}) =>
    request('GET', '/api/v1/reports/ranking?' + new URLSearchParams({ warehouseId, dim, ...params })),
  slowMoving: (warehouseId, days = 30) =>
    request('GET', `/api/v1/reports/slow-moving?warehouseId=${warehouseId}&days=${days}`),
  trend: (warehouseId) => request('GET', `/api/v1/reports/trend?warehouseId=${warehouseId}`),
  ledger: (params) => request('GET', '/api/v1/ledger?' + new URLSearchParams(params)),
  reverseFlow: (flowNo, reason) =>
    request('POST', `/api/v1/ledger/${encodeURIComponent(flowNo)}/reverse`, { reason }),
  users: () => request('GET', '/api/v1/users'),
  createUser: (body) => request('POST', '/api/v1/users', body),
  setUserStatus: (id, enabled) => request('POST', `/api/v1/users/${id}/status`, { enabled }),
  resetUserPassword: (id, password) => request('POST', `/api/v1/users/${id}/password`, { password }),

  // ---- AI 试衣 ----
  tryonStatus: () => request('GET', '/api/v1/tryon/status'),
  tryonCreate: (body) => request('POST', '/api/v1/tryon/tasks', body, { timeout: 30000 }),
  tryonTasks: (page = 1, size = 20) =>
    request('GET', '/api/v1/tryon/tasks?' + new URLSearchParams({ page, size })),
  tryonTask: (id) => request('GET', '/api/v1/tryon/tasks/' + id),
}

/** 导出 xlsx：必须带 token，所以不能直接 window.open 一个链接。 */
export async function downloadExport(kind, warehouseId, params = {}) {
  const qs = new URLSearchParams({ type: kind, warehouseId, ...params })
  const resp = await fetch(apiUrl(`/api/v1/reports/export?${qs}`), {
    headers: session.token ? { Authorization: 'Bearer ' + session.token } : {},
  })
  if (!resp.ok) throw new BizError(resp.status, '导出失败')
  const blob = await resp.blob()
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `${kind}-${new Date().toISOString().slice(0, 10)}.xlsx`
  a.click()
  URL.revokeObjectURL(url)
}
