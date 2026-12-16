<script setup>
import { onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api, session } from '../api'
import { scanner } from '../scanner'
import { toast } from '../toast'

const props = defineProps({ warehouseId: { type: Number, required: true } })
const route = useRoute()
const router = useRouter()
const data = ref({ colors: [], rows: [], colorTotals: {}, grandTotal: 0 })
const filters = ref({ keyword: String(route.query.keyword || ''), supplierId: '', season: '', color: '' })
const meta = ref({ suppliers: [], seasonsInUse: [] })
const barcode = ref('')
const scanned = ref(null)
const loading = ref(false)
const elapsed = ref(null)
const failure = ref('')
let generation = 0, timer
async function load() {
  const rev = ++generation
  const start = performance.now()
  loading.value = true
  failure.value = ''
  try {
    const args = Object.fromEntries(Object.entries(filters.value).filter(([, value]) => value))
    const result = await api.matrix(props.warehouseId, args, { timeout: 10000 })
    if (rev !== generation) return
    data.value = result
    elapsed.value = Math.round(performance.now() - start)
  } catch (e) {
    if (rev === generation) {
      data.value = { colors: [], rows: [], colorTotals: {}, grandTotal: 0 }
      failure.value = e.message
    }
  } finally {
    if (rev === generation) loading.value = false
  }
}

async function scan(useCamera = false) {
  scanned.value = null
  try {
    if (useCamera) barcode.value = await scanner.scan()
    if (!barcode.value.trim()) return
    const hit = await api.resolve(barcode.value.trim(), props.warehouseId)
    if (!hit.bound) { toast.err('条码未建档，可输入货号查询'); return }
    scanned.value = hit
    filters.value.keyword = hit.sku.spuNo
  } catch (e) { toast.err(e.message) }
}

onMounted(() => {
  load()
  api.meta().then((values) => { meta.value = values }).catch(() => {})
  window.addEventListener('focus', load)
  window.addEventListener('online', load)
})
onUnmounted(() => {
  generation++
  clearTimeout(timer)
  window.removeEventListener('focus', load)
  window.removeEventListener('online', load)
})
watch(filters, () => {
  generation++
  clearTimeout(timer)
  timer = setTimeout(load, 250)
}, { deep: true, flush: 'sync' })
</script>

<template>
  <div>
    <div class="card toolbar">
      <input v-model.trim="filters.keyword" placeholder="按货号 / 品名搜索" />
      <select v-model="filters.supplierId" aria-label="供货商">
        <option value="">全部供货商</option>
        <option v-for="s in meta.suppliers" :key="s.id" :value="s.id">{{ s.supplierName }}</option>
      </select>
      <select v-model="filters.season" aria-label="季节">
        <option value="">全部季节</option>
        <option v-for="s in meta.seasonsInUse" :key="s">{{ s }}</option>
      </select>
      <input v-model.trim="filters.color" placeholder="颜色（精确）" />
      <span class="pill">共 {{ data.grandTotal }} 件</span>
      <span v-if="elapsed != null" class="pill">{{ elapsed }}ms</span>
      <button class="btn" :disabled="loading" @click="load">{{ loading ? '刷新中…' : '刷新' }}</button>
    </div>
    <form class="card toolbar" @submit.prevent="scan()">
      <input v-model.trim="barcode" maxlength="64" placeholder="查询条码 / 扫码枪回车" />
      <button class="btn">查询条码</button>
      <button v-if="scanner.available()" type="button" class="btn" @click="scan(true)">相机</button>
      <strong v-if="scanned">{{ scanned.sku.spuNo }} · {{ scanned.sku.color }}/{{ scanned.sku.size }} · 库存 {{ scanned.stockQty }} 件</strong>
    </form>
    <p v-if="failure" role="alert">{{ failure }}</p>
    <div class="card matrix-wrap">
      <table class="matrix">
        <thead>
          <tr>
            <th class="sticky-1">货号</th>
            <th class="sticky-2">尺码</th>
            <th v-for="c in data.colors" :key="c" class="col">{{ c }}</th>
            <th style="text-align: right">行合计</th>
          </tr>
          <tr class="totals">
            <td class="sticky-1 muted">颜色合计</td>
            <td class="sticky-2"></td>
            <td v-for="c in data.colors" :key="c" class="num">{{ data.colorTotals[c] }}</td>
            <td class="num" style="text-align: right">{{ data.grandTotal }}</td>
          </tr>
        </thead>
        <tbody>
          <tr v-for="r in data.rows" :key="r.spuNo + '|' + r.size">
            <td class="sticky-1">
              <div>{{ r.spuName }}</div>
              <div class="row" style="gap: 6px; margin-top: 2px">
                <span class="mono muted" style="font-size: 11.5px">{{ r.spuNo }}</span>
                <button v-if="session.can('tryon:use')" type="button" class="btn-ghost"
                        style="padding: 1px 6px; font-size: 11px"
                        @click="router.push({ path: '/tryon', query: { spuNo: r.spuNo } })">试衣</button>
              </div>
            </td>
            <td class="sticky-2"><strong>{{ r.size }}</strong></td>
            <td v-for="c in data.colors" :key="c" class="num">
              {{ r.cells[c] ?? 0 }}
            </td>
            <td class="num" style="text-align: right; font-weight: 600">{{ r.rowTotal }}</td>
          </tr>
          <tr v-if="!data.rows.length">
            <td :colspan="data.colors.length + 3" class="muted" style="padding: 40px; text-align: center">
              没有匹配的款。试试清空筛选，或到「扫码入库」先把货入进来。
            </td>
          </tr>
        </tbody>
      </table>
    </div>


  </div>
</template>

<style scoped>
.toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: center;
  padding: 12px 14px;
  margin-bottom: 14px;
}
.matrix-wrap {
  overflow: auto;
  max-height: calc(100vh - 220px);
}
.matrix {
  border-collapse: separate;
  border-spacing: 0;
  min-width: 720px;
}
.matrix th,
.matrix td {
  border-bottom: 1px solid var(--line);
  padding: 9px 12px;
  text-align: center;
}
.matrix th:first-child,
.matrix td:first-child,
.matrix th:nth-child(2),
.matrix td:nth-child(2) {
  text-align: left;
}
.col {
  min-width: 62px;
}
.sticky-1 {
  position: sticky;
  left: 0;
  background: var(--card);
  z-index: 2;
  min-width: 150px;
}
.sticky-2 {
  position: sticky;
  left: 150px;
  background: var(--card);
  z-index: 2;
  min-width: 64px;
}
thead .sticky-1,
thead .sticky-2 {
  background: #fbf7ef;
  z-index: 3;
}
.totals td {
  background: #fbf7ef;
  font-size: 12.5px;
  color: var(--ink-2);
}
</style>
