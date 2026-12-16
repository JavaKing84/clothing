<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { api, session } from '../api'
import { toast } from '../toast'

const props = defineProps({ warehouseId: { type: Number, default: 1 } })

const TYPES = [
  { v: '', label: '全部类型' },
  { v: 1, label: '入库' },
  { v: 2, label: '出库' },
  { v: 3, label: '撤销冲正' },
  { v: 4, label: '调拨出' },
  { v: 5, label: '调拨入' },
  { v: 6, label: '盘点调整' },
  { v: 7, label: '退货入库' },
  { v: 8, label: '价格调整' },
]

const FLOW_LABELS = {
  IN: '入库',
  SALE: '出库',
  REVERSE: '撤销冲正',
  TRANSFER_OUT: '调拨出',
  TRANSFER_IN: '调拨入',
  STOCKTAKE: '盘点调整',
  RETURN: '退货入库',
  PRICE_ADJUST: '价格调整',
}

const type = ref('')
const spuNo = ref('')
const operatorId = ref('')
const from = ref('')
const to = ref('')
const users = ref([])
const list = ref([])
const total = ref(0)
const page = ref(1)
const size = 20
const busy = ref(false)

const canReverseAny = computed(() => session.can('ledger:reverse'))
const canReverseSelf = computed(() => session.can('ledger:reverse:self'))
const isOwner = computed(() => session.can('user:manage'))

async function load() {
  busy.value = true
  try {
    const params = { warehouseId: props.warehouseId, page: page.value, size }
    if (type.value !== '') params.type = type.value
    if (spuNo.value.trim()) params.spuNo = spuNo.value.trim()
    if (operatorId.value) params.operatorId = operatorId.value
    if (from.value) params.from = from.value
    if (to.value) params.to = to.value
    const d = await api.ledger(params)
    list.value = d.records || d.list || []
    total.value = d.total || 0
  } catch (e) {
    toast.err(e.message || '流水加载失败')
  } finally {
    busy.value = false
  }
}

onMounted(async () => {
  load()
  if (isOwner.value) {
    try { users.value = await api.users() } catch { /* ignore */ }
  }
})
watch([type, operatorId, from, to, () => props.warehouseId, page], load)

function search() {
  page.value = 1
  load()
}

function canReverseRow(f) {
  if (f.status !== 1 || f.flowType === 'REVERSE' || f.flowType === 'PRICE_ADJUST') return false
  if (canReverseAny.value) return true
  if (canReverseSelf.value && f.operatorId === session.user?.id) {
    const ageMs = Date.now() - new Date(f.createTime).getTime()
    return ageMs <= 24 * 3600 * 1000
  }
  return false
}

async function reverseRow(f) {
  const reason = window.prompt(`撤销流水 ${f.flowNo}（${f.spuNo} ${f.color}/${f.size}），请输入撤销原因（原记录会保留并插入反向冲正流水）：`, '误操作撤销')
  if (reason === null) return
  try {
    const res = await api.reverseFlow(f.flowNo, reason.trim() || '手工撤销')
    toast.ok(`已冲正：${res.revertFlowNo || '完成'}，库存已回补`)
    await load()
  } catch (e) {
    toast.err(e.message || '撤销失败')
  }
}

/** 冲正流水金额为负、数量为 0 的是"价格调整"：这是对账最容易看错的一行，单独标色。 */
function rowClass(f) {
  if (f.status === 2) return 'reversed-origin'
  if (f.flowType === 'PRICE_ADJUST') return 'adjust'
  if (f.flowType === 'REVERSE') return 'reverse'
  return ''
}
</script>

<template>
  <div>
    <div class="card toolbar">
      <select v-model="type" style="width: 125px">
        <option v-for="t in TYPES" :key="t.v" :value="t.v">{{ t.label }}</option>
      </select>
      <input v-model="spuNo" placeholder="货号，如 W26-1003" style="width: 170px" @keyup.enter="search" />
      <select v-if="users.length" v-model="operatorId" style="width: 125px">
        <option value="">全部操作人</option>
        <option v-for="u in users" :key="u.id" :value="u.id">{{ u.nickname }}</option>
      </select>
      <input v-model="from" type="date" title="开始日期" />
      <input v-model="to" type="date" title="结束日期" />
      <button class="btn" :disabled="busy" @click="search">{{ busy ? '查询中…' : '查询' }}</button>
      <span class="grow"></span>
      <span class="pill">共 {{ total }} 条</span>
      <div class="row">
        <button class="btn" :disabled="page <= 1" @click="page--">上一页</button>
        <span class="num muted">{{ page }}</span>
        <button class="btn" :disabled="page * size >= total" @click="page++">下一页</button>
      </div>
    </div>

    <div class="card table-wrap">
      <table>
        <thead>
          <tr>
            <th>流水号</th>
            <th>类型</th>
            <th>款号 / 颜色尺码</th>
            <th style="text-align: right">数量</th>
            <th style="text-align: right">结存</th>
            <th style="text-align: right">金额</th>
            <th>单据</th>
            <th>操作人</th>
            <th>时间</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="f in list" :key="f.flowNo" :class="rowClass(f)">
            <td class="mono">{{ f.flowNo }}</td>
            <td>
              <span class="pill" :class="{ 'pill-accent': f.signedQty < 0 }">
                {{ FLOW_LABELS[f.flowType] || f.flowType }}
              </span>
              <span v-if="f.status === 2" class="pill pill-warn" style="margin-left:4px">已撤销</span>
            </td>
            <td>
              <div>{{ f.spuNo }} <span class="muted">{{ f.color }}/{{ f.size }}</span></div>
              <div class="muted" style="font-size: 11.5px">{{ f.spuName }}</div>
            </td>
            <td class="num" style="text-align: right" :style="{ color: f.signedQty < 0 ? 'var(--accent)' : 'var(--ok)' }">
              {{ f.signedQty > 0 ? '+' : '' }}{{ f.signedQty }}
            </td>
            <td class="num muted" style="text-align: right">{{ f.beforeQty }} → {{ f.afterQty }}</td>
            <td class="num" style="text-align: right">{{ f.salePrice == null ? '—' : Number(f.salePrice).toFixed(2) }}</td>
            <td class="mono muted">{{ f.bizNo || '—' }}</td>
            <td>{{ f.operatorName }}</td>
            <td class="muted mono">{{ (f.createTime || '').slice(5, 16) }}</td>
            <td>
              <button v-if="canReverseRow(f)" class="btn-ghost" @click="reverseRow(f)">撤销</button>
              <span v-else-if="f.flowType === 'REVERSE' && f.revertFlowNo" class="mono muted" :title="'原流水：' + f.revertFlowNo">
                冲 {{ f.revertFlowNo.slice(-6) }}
              </span>
              <span v-else-if="f.status === 2" class="muted">已冲正</span>
              <span v-else class="muted">—</span>
            </td>
          </tr>
          <tr v-if="!list.length">
            <td colspan="10" class="muted" style="text-align: center; padding: 40px">没有符合条件的流水</td>
          </tr>
        </tbody>
      </table>
    </div>

    <p class="muted note">
      台账号「数量」是正数业务量，带符号的「±」才是库存增减；价格调整流水数量为 0、金额为负，记录整单折扣；
      撤销采用红字冲正（追加反向流水并保留原流水留痕），一年以上历史随时可查。
    </p>
  </div>
</template>

<style scoped>
.toolbar {
  display: flex;
  gap: 8px;
  align-items: center;
  padding: 12px 14px;
  margin-bottom: 14px;
  flex-wrap: wrap;
}
.table-wrap {
  overflow: auto;
  max-height: calc(100vh - 250px);
}
tr.adjust td { background: #fdf6ec; }
tr.reverse td { background: #f7efee; }
tr.reversed-origin td { opacity: 0.65; }
.note {
  margin-top: 12px;
  font-size: 12.5px;
  line-height: 1.9;
  max-width: 860px;
}
</style>
