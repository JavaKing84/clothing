<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api, session } from './api'
import { flush, queueVersion, orders, orderScope, retry, removeConflict } from './order-queue'
import { isWeChatBrowser } from './scanner'
import { toast, toasts } from './toast'

const route = useRoute()
const router = useRouter()
const isBare = computed(() => route.path === '/login' || route.meta.bare)
const user = computed(() => session.user)
const warehouseId = ref(null)
const warehouses = ref([])
const warehouseError = ref('')
const queue = ref([])
const showQueue = ref(false)
const legacy = ref(false)
const online = ref(typeof navigator === 'undefined' ? true : navigator.onLine)
const inWeChat = isWeChatBrowser()
const alertCount = ref(0)
const pending = computed(() => queue.value.filter((r) => r.state !== 'done').length)

const list = [
  { path: '/home', title: '首页', badge: true },
  { path: '/sale', title: '扫码开单' },
  { path: '/inbound', title: '扫码入库' },
  { path: '/stock', title: '库存矩阵', badge: true },
  { path: '/tryon', title: 'AI 试衣', perm: 'tryon:use' },
  { path: '/stocktake', title: '盘点挂账' },
  { path: '/returns', title: '退换货' },
  { path: '/transfer', title: '门店调拨' },
  { path: '/report', title: '经营报表', perm: 'report:read' },
  { path: '/ledger', title: '出入库流水' },
  { path: '/catalog', title: '商品建档', perm: 'catalog:write' },
  { path: '/users', title: '员工管理', perm: 'user:manage' },
]
const navs = computed(() => list.filter((n) => !n.perm || session.can(n.perm)))

async function refreshQueue() {
  const scope = orderScope()
  try {
    const result = await orders(scope)
    if (scope === orderScope()) queue.value = result
  } catch (e) {
    toast.err('读取本地单据失败：' + e.message)
  }
}

async function refreshAlertCount() {
  if (!warehouseId.value || !session.token) { alertCount.value = 0; return }
  try {
    const list = await api.alerts(warehouseId.value)
    alertCount.value = Array.isArray(list) ? list.length : 0
  } catch { /* 断网时不报错 */ }
}

async function loadWarehouses() {
  const scope = orderScope()
  if (!scope) { warehouses.value = []; warehouseId.value = null; return }
  const key = 'yl.warehouses.' + scope
  function install(list) {
    warehouses.value = list
    const current = Number(localStorage.getItem('yl.warehouse.' + scope))
    warehouseId.value = list.find((w) => w.id === current)?.id || list.find((w) => w.isDefault)?.id || list[0]?.id
    warehouseError.value = list.length ? '' : '当前账号没有可用仓库'
  }
  try { install(JSON.parse(localStorage.getItem(key) || '[]')) } catch { /* ignore old cache */ }
  try {
    const result = await api.warehouses()
    if (scope !== orderScope()) return
    install(result)
    localStorage.setItem(key, JSON.stringify(result))
    refreshAlertCount()
  } catch (e) {
    if (scope === orderScope() && !warehouseId.value) warehouseError.value = '请联网加载仓库：' + e.message
  }
}

function syncNow() {
  flush().then(() => refreshAlertCount()).catch((e) => toast.err('本机单据同步异常：' + e.message))
}

watch([isBare, user], () => {
  showQueue.value = false
  queue.value = []
  refreshQueue()
  loadWarehouses()
  syncNow()
}, { immediate: true })
watch(queueVersion, refreshQueue)
watch(warehouseId, refreshAlertCount)

let timer
function handleOnline() {
  online.value = true
  syncNow()
}
function handleOffline() {
  online.value = false
}
onMounted(() => {
  window.addEventListener('online', handleOnline)
  window.addEventListener('offline', handleOffline)
  window.addEventListener('focus', syncNow)
  timer = setInterval(syncNow, 20000)
  try { legacy.value = JSON.parse(localStorage.getItem('yl.offline.queue') || '[]').length > 0 } catch { /* old data untouched */ }
})
onUnmounted(() => {
  window.removeEventListener('online', handleOnline)
  window.removeEventListener('offline', handleOffline)
  window.removeEventListener('focus', syncNow)
  clearInterval(timer)
})

function switchWarehouse(e) {
  const next = Number(e.target.value)
  if (next === warehouseId.value || !warehouses.value.some((w) => w.id === next)) return
  if (!window.confirm('切换仓库会清空未提交草稿；已保存单据仍按原仓库补传。现在切换？')) {
    e.target.value = warehouseId.value
    return
  }
  warehouseId.value = next
  localStorage.setItem('yl.warehouse.' + orderScope(), String(next))
}

function logout() {
  sessionStorage.setItem('yl.manualLogout', '1')
  session.clear()
  router.push('/login')
}

async function unbindWeChat() {
  if (!window.confirm('解绑后下次从公众号进入需要重新用手机号验证，确认解绑？')) return
  try {
    await api.wechatUnbind()
    toast.ok('已解绑当前账号微信')
  } catch (e) {
    toast.err(e.message)
  }
}

async function retryRow(id) {
  try { await retry(id) } catch (e) { toast.err(e.message) }
}

async function discardRow(id) {
  if (!window.confirm('此单未入账。确定删除本机记录吗？')) return
  try { await removeConflict(id) } catch (e) { toast.err(e.message) }
}

function printOrder(r) {
  router.push(`/print/${r.kind === 'inbound' ? 'inbound' : 'sale'}/${r.orderNo}`)
}
</script>

<template>
  <div v-if="isBare" class="bare-wrap">
    <router-view :warehouse-id="warehouseId || 1" :warehouses="warehouses" />
  </div>
  <div v-else class="shell">
    <aside class="side">
      <strong>{{ user?.shopName || '衣恋时尚女装' }} · 扫码出入库</strong>
      <nav>
        <router-link v-for="n in navs" :key="n.path" :to="n.path" class="nav" active-class="nav-on">
          <span>{{ n.title }}</span>
          <span v-if="n.badge && alertCount > 0" class="dot" :title="`待补货 ${alertCount} 款`">{{ alertCount }}</span>
        </router-link>
      </nav>
      <div class="side-foot">
        <span>{{ user?.nickname }} · {{ user?.roleLabel }}</span>
        <div class="row">
          <button v-if="inWeChat" class="btn-ghost" @click="unbindWeChat">解绑微信</button>
          <button class="btn-ghost" @click="logout">退出登录</button>
        </div>
      </div>
    </aside>
    <main class="main">
      <div v-if="!online" class="offline-bar" role="alert">
        当前处于断网离线模式：确认开单/入库将暂存本机，恢复 WiFi 后自动补传入账。
      </div>
      <header class="top spread">
        <h1>{{ route.meta.title }}</h1>
        <div class="row top-actions">
          <label>仓库
            <select :value="warehouseId" @change="switchWarehouse">
              <option v-for="w in warehouses" :key="w.id" :value="w.id">{{ w.warehouseName }}</option>
            </select>
          </label>
          <button class="btn" @click="showQueue = !showQueue">单据同步{{ pending ? `（${pending}）` : '' }}</button>
        </div>
      </header>
      <section v-if="showQueue" class="card queue">
        <div class="spread"><h3>本机单据</h3><button class="btn" @click="syncNow">立即同步</button></div>
        <p class="muted">联网时自动重试，只同步当前账号的单据；库存不足等冲突需核对后处理。</p>
        <p v-if="legacy" role="alert">发现旧版离线条码记录。旧记录保留在设备上，须由店主核对原店员、仓库和实收后手工补录。</p>
        <p v-if="!queue.length" class="muted">没有本机单据。</p>
        <div v-for="r in [...queue].reverse()" :key="r.id" class="queue-row">
          <span>{{ r.kind === 'inbound' ? '入库' : '销售' }} · {{ warehouses.find(w => w.id === r.body.warehouseId)?.warehouseName || r.body.warehouseId }} · {{ new Date(r.at).toLocaleString() }}</span>
          <div v-if="r.state === 'done'" class="row">
            <strong>已入账 {{ r.orderNo }}</strong>
            <button class="btn-ghost" @click="printOrder(r)">打印单据</button>
          </div>
          <template v-else-if="r.state === 'conflict'">
            <span role="alert">{{ r.reason }}</span>
            <small>条目：{{ r.body.lines.map(l => (l.barcode || ('SKU ' + l.skuId)) + ' × ' + l.qty).join('、') }}</small>
            <div class="row"><button class="btn" @click="retryRow(r.id)">重新核对并补传</button>
              <button class="btn-ghost" @click="discardRow(r.id)">删除未入账记录</button></div>
          </template>
          <span v-else>待确认入账</span>
        </div>
      </section>
      <p v-if="warehouseError" role="alert">{{ warehouseError }} <button class="btn" @click="loadWarehouses">重试</button></p>
      <router-view v-if="warehouseId" :key="route.path + ':' + warehouseId" :warehouse-id="warehouseId" :warehouses="warehouses" />
    </main>
  </div>
  <div class="toasts" aria-live="polite">
    <div v-for="t in toasts" :key="t.id" class="toast" :class="'toast-' + t.type">{{ t.text }}</div>
  </div>
</template>

<style scoped>
.bare-wrap { min-height: 100dvh }
.shell { display:grid;grid-template-columns:208px minmax(0,1fr);min-height:100dvh }
.side { background:#fbf7ef;border-right:1px solid var(--line);padding:16px;display:flex;flex-direction:column;gap:14px }
.side nav { display:grid;gap:2px }
.nav { display:flex;align-items:center;justify-content:space-between;padding:9px 10px;border-radius:6px;color:inherit;text-decoration:none;white-space:nowrap }
.nav-on { background:var(--accent-soft);font-weight:700 }
.dot { min-width:18px;height:18px;padding:0 5px;border-radius:999px;background:var(--accent);color:#fff;font-size:11px;display:inline-grid;place-items:center;font-weight:700 }
.main { padding:16px;min-width:0 }
.top { gap:10px;flex-wrap:wrap;margin-bottom:16px }
.top-actions { flex-wrap:wrap }
.side-foot { margin-top:auto }
.queue { padding:14px;margin-bottom:14px }
.queue-row { display:grid;gap:4px;padding:8px 0;border-top:1px solid var(--line);overflow-wrap:anywhere }
.offline-bar { padding:8px 12px;margin-bottom:12px;border-radius:8px;background:#fff7ed;border:1px solid #d97706;color:#9a3412;font-size:13px }
@media(max-width:720px) {
  .shell { grid-template-columns:minmax(0,1fr) }
  .side { border-right:0;border-bottom:1px solid var(--line);padding:10px;gap:8px;position:sticky;top:0;z-index:20 }
  .side nav { display:flex;overflow-x:auto;gap:4px;padding-bottom:2px;-webkit-overflow-scrolling:touch }
  .nav { padding:7px 10px;font-size:13px;gap:5px;flex:0 0 auto;border:1px solid var(--line);background:var(--card) }
  .nav-on { border-color:var(--accent) }
  .side-foot { display:flex;align-items:center;justify-content:space-between;font-size:12.5px }
  .main { padding:12px }
}
</style>
