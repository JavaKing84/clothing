<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { api } from '../api'
import { scanner } from '../scanner'
import { toast } from '../toast'

const props = defineProps({ warehouseId: { type: Number, required: true } })
const router = useRouter()
const tab = ref('stocktake')

// ---- 盘点状态 ----
const tasks = ref([])
const current = ref(null)
const diffs = ref([])
const scanCode = ref('')
const scanQty = ref(1)
const scanChoices = ref([])
const lastScan = ref(null)
const busy = ref(false)

// ---- 挂账状态 ----
const lossFilter = ref('OPEN')
const losses = ref([])
const lossCode = ref('')
const lossChoices = ref([])
const lossSelected = ref(null)
const lossQty = ref(1)
const lossReason = ref('')

const activeTaskNo = computed(() => current.value?.taskNo || '')

async function loadTasks() {
  try {
    tasks.value = await api.listStocktakes(props.warehouseId)
    if (!current.value && tasks.value.length) {
      const doing = tasks.value.find((t) => t.status === 'DOING') || tasks.value[0]
      await selectTask(doing.taskNo)
    }
  } catch (e) {
    toast.err(e.message || '加载盘点任务失败')
  }
}

async function selectTask(taskNo) {
  try {
    current.value = await api.stocktakeDetail(taskNo)
    diffs.value = await api.stocktakeDiff(taskNo)
  } catch (e) {
    toast.err(e.message)
  }
}

async function createTask() {
  if (busy.value) return
  busy.value = true
  try {
    const task = await api.createStocktake(props.warehouseId)
    toast.ok(`盘点单已创建：${task.taskNo}（已快照 ${task.totalItems} 个款色码）`)
    await loadTasks()
    await selectTask(task.taskNo)
  } catch (e) {
    toast.err(e.message)
  } finally {
    busy.value = false
  }
}

async function doScan(payload) {
  if (!activeTaskNo.value || busy.value) return
  busy.value = true
  try {
    const res = await api.stocktakeScan(activeTaskNo.value, payload)
    lastScan.value = res
    scanCode.value = ''
    scanQty.value = 1
    scanChoices.value = []
    await selectTask(activeTaskNo.value)
  } catch (e) {
    toast.err(e.message)
  } finally {
    busy.value = false
  }
}

async function handleScanSubmit() {
  const code = scanCode.value.trim()
  if (!code) return
  scanChoices.value = []
  try {
    const hit = await api.resolve(code, props.warehouseId)
    if (hit.bound && hit.sku) {
      await doScan({ barcode: code, skuId: hit.sku.id, qty: Number(scanQty.value || 1) })
      return
    }
    scanChoices.value = await api.search(code)
    if (!scanChoices.value.length) toast.err('条码未建档，请输入款号搜款')
  } catch (e) {
    toast.err(e.message)
  }
}

async function scanCamera() {
  try {
    const code = await scanner.scan()
    if (code) {
      scanCode.value = code
      await handleScanSubmit()
    }
  } catch (e) {
    toast.err(e.message)
  }
}

async function finishTask() {
  if (!activeTaskNo.value || busy.value) return
  if (!window.confirm('确认结束本次盘点并按差异清单调平账面库存吗？未扫码的 SKU 实盘默认为 0。')) return
  busy.value = true
  try {
    const res = await api.stocktakeFinish(activeTaskNo.value)
    toast.ok(`盘点完成：差异 ${res.diffItems} 项，净调账 ${res.totalDiffQty} 件`)
    await loadTasks()
    await selectTask(activeTaskNo.value)
  } catch (e) {
    toast.err(e.message)
  } finally {
    busy.value = false
  }
}

// ---- 挂账操作 ----
async function loadLosses() {
  try {
    const all = await api.listLoss(lossFilter.value)
    losses.value = (all || []).filter((x) => x.warehouseId === props.warehouseId)
  } catch (e) {
    toast.err(e.message || '加载挂账列表失败')
  }
}

async function resolveLossTarget() {
  const code = lossCode.value.trim()
  if (!code) return
  lossChoices.value = []
  try {
    const hit = await api.resolve(code, props.warehouseId)
    if (hit.bound && hit.sku) {
      lossSelected.value = { skuId: hit.sku.id, barcode: code, label: `${hit.sku.spuNo} · ${hit.sku.spuName} · ${hit.sku.color}/${hit.sku.size}` }
      return
    }
    lossChoices.value = await api.search(code)
    if (!lossChoices.value.length) toast.err('未找到对应条码或款号')
  } catch (e) {
    toast.err(e.message)
  }
}

async function scanLossCamera() {
  try {
    const code = await scanner.scan()
    if (code) {
      lossCode.value = code
      await resolveLossTarget()
    }
  } catch (e) {
    toast.err(e.message)
  }
}

function pickLossSku(sku) {
  lossChoices.value = []
  lossSelected.value = { skuId: sku.id, barcode: null, label: `${sku.spuNo} · ${sku.spuName} · ${sku.color}/${sku.size}` }
}

async function submitLoss() {
  if (!lossSelected.value || busy.value) return
  busy.value = true
  try {
    const res = await api.openLoss({
      barcode: lossSelected.value.barcode,
      skuId: lossSelected.value.skuId,
      warehouseId: props.warehouseId,
      qty: Number(lossQty.value || 1),
      reason: lossReason.value.trim() || '实物找不到先挂账',
    })
    toast.ok(`已挂账：${res.caseNo}（账面库存暂不扣减）`)
    lossCode.value = ''
    lossSelected.value = null
    lossQty.value = 1
    lossReason.value = ''
    await loadLosses()
  } catch (e) {
    toast.err(e.message)
  } finally {
    busy.value = false
  }
}

async function closeLoss(c, deduct) {
  const msg = deduct ? `确认 ${c.spuNo} ${c.color}/${c.size} × ${c.qty} 确认丢失并扣减库存？` : `确认已找到 ${c.spuNo}，关闭挂账且不动库存？`
  if (!window.confirm(msg)) return
  try {
    await api.closeLoss(c.caseNo, deduct)
    toast.ok(deduct ? '已核销并扣减库存' : '货已找到，挂账已关闭')
    await loadLosses()
  } catch (e) {
    toast.err(e.message)
  }
}

onMounted(() => { loadTasks(); loadLosses() })
watch(() => props.warehouseId, () => { current.value = null; loadTasks(); loadLosses() })
watch(lossFilter, loadLosses)
</script>

<template>
  <div class="st-wrap">
    <div class="row tabs">
      <button class="btn" :class="{ 'btn-primary': tab === 'stocktake' }" @click="tab = 'stocktake'">扫码盘点</button>
      <button class="btn" :class="{ 'btn-primary': tab === 'loss' }" @click="tab = 'loss'">实物找不到挂账</button>
    </div>

    <template v-if="tab === 'stocktake'">
      <section class="card pad">
        <div class="spread wrap-row">
          <div>
            <h2>扫码盘点</h2>
            <p class="muted">先建盘点单快照账面数量，拿手机逐件扫，系统自动比对并生成差异清单。</p>
          </div>
          <div class="row wrap-row">
            <button class="btn btn-primary" :disabled="busy" @click="createTask">新建盘点任务</button>
            <button v-if="current" class="btn" @click="router.push(`/print/stocktake/${current.taskNo}`)">打印盘点表</button>
          </div>
        </div>

        <div class="row wrap-row" style="margin-top: 12px">
          <label>选择盘点单
            <select :value="activeTaskNo" @change="selectTask($event.target.value)">
              <option v-for="t in tasks" :key="t.taskNo" :value="t.taskNo">
                {{ t.taskNo }} · {{ t.status === 'DOING' ? '盘点中' : '已完成' }} · 已扫 {{ t.scannedItems }}/{{ t.totalItems }} · 差异 {{ t.diffItems }}
              </option>
            </select>
          </label>
          <button v-if="current?.status === 'DOING'" class="btn btn-accent" style="margin-top: 18px" :disabled="busy" @click="finishTask">
            完成盘点并调平库存
          </button>
        </div>

        <template v-if="current?.status === 'DOING'">
          <form class="row wrap-row" style="margin-top: 12px" @submit.prevent="handleScanSubmit">
            <input v-model="scanCode" placeholder="扫吊牌条码 / 输入货号搜款" style="flex: 1; min-width: 180px" />
            <input v-model.number="scanQty" type="number" min="1" max="500" style="width: 85px" title="每次累加件数" />
            <button class="btn btn-primary" :disabled="busy">录入实盘</button>
            <button v-if="scanner.available()" type="button" class="btn" @click="scanCamera">相机扫码</button>
          </form>

          <div v-if="scanChoices.length" class="choices">
            <button v-for="sku in scanChoices" :key="sku.id" class="btn" @click="doScan({ skuId: sku.id, qty: Number(scanQty || 1) })">
              {{ sku.spuNo }} · {{ sku.spuName }} · {{ sku.color }}/{{ sku.size }}
            </button>
          </div>

          <div v-if="lastScan" class="scan-hit">
            <strong>最近扫码：{{ lastScan.spuNo }} {{ lastScan.color }}/{{ lastScan.size }}</strong>
            <span>账面 {{ lastScan.bookQty }} 件 · 实盘 {{ lastScan.actualQty }} 件 · 差异
              <b :style="{ color: lastScan.diff === 0 ? 'var(--ok)' : 'var(--accent)' }">
                {{ lastScan.diff > 0 ? '+' : '' }}{{ lastScan.diff }}
              </b>
            </span>
          </div>
        </template>
      </section>

      <section v-if="current" class="card pad">
        <div class="spread" style="margin-bottom: 10px">
          <h3>差异清单（{{ diffs.length }} 项）</h3>
          <span class="muted">单号 {{ current.taskNo }} · 发起人 {{ current.operatorName }}</span>
        </div>
        <div class="table-wrap">
          <table>
            <thead>
              <tr><th>货号</th><th>品名</th><th>颜色 / 尺码</th><th style="text-align:right">账面</th><th style="text-align:right">实盘</th><th style="text-align:right">差异</th></tr>
            </thead>
            <tbody>
              <tr v-for="d in diffs" :key="d.skuId">
                <td class="mono">{{ d.spuNo }}</td>
                <td>{{ d.spuName }}</td>
                <td>{{ d.color }} / {{ d.size }}</td>
                <td class="num" style="text-align:right">{{ d.bookQty }}</td>
                <td class="num" style="text-align:right">{{ d.actualQty }}</td>
                <td class="num" style="text-align:right; font-weight:700"
                    :style="{ color: (d.actualQty - d.bookQty) < 0 ? 'var(--accent)' : 'var(--ok)' }">
                  {{ d.actualQty - d.bookQty > 0 ? '+' : '' }}{{ d.actualQty - d.bookQty }}
                </td>
              </tr>
              <tr v-if="!diffs.length"><td colspan="6" class="muted" style="text-align:center; padding: 28px">暂无差异（账实完全相符）</td></tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>

    <template v-else>
      <section class="card pad">
        <h2>实物找不到先挂账</h2>
        <p class="muted">开单或盘点发现实物暂时找不到时，先登记挂账但不动账面库存；找到后再关闭，确认丢了再核销扣减。</p>
        <form class="row wrap-row" style="margin-top: 10px" @submit.prevent="resolveLossTarget">
          <input v-model="lossCode" placeholder="扫吊牌 / 输入货号定位款式" style="flex: 1; min-width: 180px" />
          <button class="btn btn-primary">定位商品</button>
          <button v-if="scanner.available()" type="button" class="btn" @click="scanLossCamera">相机扫码</button>
        </form>
        <div v-if="lossChoices.length" class="choices">
          <button v-for="sku in lossChoices" :key="sku.id" class="btn" @click="pickLossSku(sku)">
            {{ sku.spuNo }} · {{ sku.spuName }} · {{ sku.color }}/{{ sku.size }}
          </button>
        </div>
        <div v-if="lossSelected" class="scan-hit" style="margin-top: 10px">
          <strong>{{ lossSelected.label }}</strong>
          <div class="row wrap-row">
            <label>件数<input v-model.number="lossQty" type="number" min="1" style="width: 80px" /></label>
            <label style="flex:1">原因<input v-model="lossReason" placeholder="如：试衣间/仓库翻找中" /></label>
            <button class="btn btn-accent" style="margin-top: 18px" :disabled="busy" @click="submitLoss">登记挂账</button>
          </div>
        </div>
      </section>

      <section class="card pad">
        <div class="spread" style="margin-bottom: 10px">
          <h3>挂账记录</h3>
          <div class="row">
            <button class="btn" :class="{ 'btn-primary': lossFilter === 'OPEN' }" @click="lossFilter = 'OPEN'">挂账中</button>
            <button class="btn" :class="{ 'btn-primary': lossFilter === '' }" @click="lossFilter = ''">全部</button>
          </div>
        </div>
        <div class="table-wrap">
          <table>
            <thead>
              <tr><th>挂账单号</th><th>商品</th><th>件数</th><th>原因</th><th>状态</th><th>操作</th></tr>
            </thead>
            <tbody>
              <tr v-for="c in losses" :key="c.caseNo">
                <td class="mono">{{ c.caseNo }}</td>
                <td>{{ c.spuNo }} {{ c.spuName }} <span class="muted">{{ c.color }}/{{ c.size }}</span></td>
                <td class="num">{{ c.qty }}</td>
                <td>{{ c.reason || '—' }}</td>
                <td><span class="pill" :class="c.status === 'OPEN' ? 'pill-warn' : 'pill-ok'">{{ c.status === 'OPEN' ? '待核查' : '已核销' }}</span></td>
                <td class="row">
                  <template v-if="c.status === 'OPEN'">
                    <button class="btn" @click="closeLoss(c, false)">已找到</button>
                    <button class="btn btn-accent" @click="closeLoss(c, true)">确认丢失</button>
                  </template>
                  <span v-else class="muted">已处理</span>
                </td>
              </tr>
              <tr v-if="!losses.length"><td colspan="6" class="muted" style="text-align:center; padding: 28px">暂无挂账记录</td></tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.st-wrap { display: grid; gap: 14px }
.pad { padding: 16px }
.tabs { gap: 8px }
.wrap-row { flex-wrap: wrap; gap: 10px }
label { display: grid; gap: 4px }
.choices { display: grid; gap: 6px; margin-top: 8px }
.scan-hit { margin-top: 10px; padding: 10px 12px; border-radius: 8px; background: #fbf7ef; border: 1px solid var(--line); display: grid; gap: 6px }
.table-wrap { overflow-x: auto }
</style>
