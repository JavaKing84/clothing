<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { api, downloadExport, BizError, session } from '../api'
import { toast } from '../toast'

const props = defineProps({ warehouseId: { type: Number, default: 1 } })

const overview = ref(null)
const team = ref([])
const bySupplier = ref([])
const profit = ref(null)
const profitDenied = ref(false)
const ranking = ref([])
const slowMoving = ref([])
const trend = ref([])
const dim = ref('qty')
const from = ref('')
const to = ref('')
const busy = ref(false)

const isOwner = computed(() => session.can('report:profit:read'))
const rangeParams = computed(() => {
  const p = {}
  if (from.value) p.from = from.value
  if (to.value) p.to = to.value
  return p
})

const maxTrend = computed(() => Math.max(1, ...trend.value.map((t) => Number(t.amount || 0))))

async function load() {
  busy.value = true
  try {
    team.value = await api.byClerk(props.warehouseId, rangeParams.value)
    if (!isOwner.value) return
    const [ov, rk, tr, sm, sup] = await Promise.all([
      api.overview(props.warehouseId),
      api.ranking(props.warehouseId, dim.value, rangeParams.value),
      api.trend(props.warehouseId),
      api.slowMoving(props.warehouseId, 30),
      api.bySupplier(props.warehouseId, rangeParams.value),
    ])
    overview.value = ov
    ranking.value = rk || []
    trend.value = tr || []
    slowMoving.value = sm || []
    bySupplier.value = sup || []

    try {
      profit.value = await api.profit(props.warehouseId, rangeParams.value)
      profitDenied.value = false
    } catch (e) {
      if (e instanceof BizError && e.code === 403) profitDenied.value = true
      else throw e
    }
  } catch (e) {
    toast.err(e.message || '报表加载失败')
  } finally {
    busy.value = false
  }
}

onMounted(load)
watch([() => props.warehouseId, dim, from, to], load)

async function exportXlsx(kind) {
  try {
    await downloadExport(kind, props.warehouseId, rangeParams.value)
    toast.ok('已生成 Excel，注意浏览器下载栏')
  } catch (e) {
    toast.err(e.message || '导出失败')
  }
}

const money = (n) => Number(n || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
</script>

<template>
  <div class="rep-wrap">
    <div v-if="isOwner" class="card bar">
      <div class="row wrap-row">
        <label>开始<input v-model="from" type="date" /></label>
        <label>结束<input v-model="to" type="date" /></label>
        <button class="btn" @click="from = ''; to = ''">清空日期</button>
      </div>
      <div class="row wrap-row">
        <button class="btn" @click="exportXlsx('sales')">导出销售 Excel</button>
        <button class="btn" @click="exportXlsx('stock')">导出库存 Excel</button>
        <button class="btn" @click="exportXlsx('ledger')">导出流水 Excel</button>
      </div>
    </div>

    <div v-if="isOwner" class="cards">
      <div class="card stat">
        <div class="label">今日营业额</div>
        <div class="value num">¥{{ money(overview?.todayAmount) }}</div>
        <div class="foot muted">{{ overview?.todayQty || 0 }} 件 · {{ overview?.todayOrders || 0 }} 单</div>
      </div>
      <div class="card stat">
        <div class="label">本周 / 本月</div>
        <div class="value num">¥{{ money(overview?.weekAmount) }}</div>
        <div class="foot muted">本月 ¥{{ money(overview?.monthAmount) }}</div>
      </div>
      <div class="card stat">
        <div class="label">毛利（仅店主可见）</div>
        <div class="value num" v-if="profit">
          ¥{{ money(profit.gross) }}
          <span class="pill pill-ok" style="vertical-align: middle">毛利率 {{ profit.margin }}%</span>
        </div>
        <div class="value" v-else style="font-size: 15px; color: var(--muted)">无权查看（403）</div>
        <div class="foot muted" v-if="profit">实收 ¥{{ money(profit.revenue) }} − 成本 ¥{{ money(profit.cost) }}</div>
      </div>
      <div class="card stat">
        <div class="label">待补货 / 待查挂账</div>
        <div class="value num">{{ overview?.alertCount || 0 }} 款</div>
        <div class="foot muted">挂账 {{ overview?.pendingLoss || 0 }} 笔待核</div>
      </div>
    </div>

    <div v-if="isOwner && trend.length" class="card stat">
      <div class="spread" style="margin-bottom: 10px">
        <h3>近 7 天营业额趋势</h3>
        <span class="muted">近 7 天实时流水统计</span>
      </div>
      <div class="bars">
        <div v-for="t in trend" :key="t.date" class="bar-col">
          <div class="bar-val num">¥{{ Number(t.amount || 0).toFixed(0) }}</div>
          <div class="bar-track">
            <div class="bar-fill" :style="{ height: Math.max(4, Math.round((Number(t.amount || 0) / maxTrend) * 100)) + '%' }"></div>
          </div>
          <div class="bar-lbl mono">{{ String(t.date).slice(5) }}</div>
          <div class="muted" style="font-size: 11px">{{ t.qty }}件</div>
        </div>
      </div>
    </div>

    <div v-if="isOwner" class="card table-card">
      <div class="spread head">
        <div>
          <h3>销量排行</h3>
          <p class="muted">口径：营业额按实收统计，退货与价格调整一并计入</p>
        </div>
        <div class="row">
          <button class="btn" :class="{ 'btn-primary': dim === 'qty' }" @click="dim = 'qty'">按件数</button>
          <button class="btn" :class="{ 'btn-primary': dim === 'amount' }" @click="dim = 'amount'">按金额</button>
        </div>
      </div>
      <div class="table-wrap">
        <table>
          <thead>
            <tr><th style="width: 56px">#</th><th>款号</th><th>名称</th><th style="text-align: right">件数</th><th style="text-align: right">金额</th></tr>
          </thead>
          <tbody>
            <tr v-for="(r, i) in ranking" :key="r.label">
              <td class="muted">{{ i + 1 }}</td>
              <td class="mono">{{ r.label }}</td>
              <td>{{ r.subLabel }}</td>
              <td class="num" style="text-align: right">{{ r.qty }}</td>
              <td class="num" style="text-align: right">¥{{ money(r.amount) }}</td>
            </tr>
            <tr v-if="!ranking.length"><td colspan="5" class="muted" style="text-align: center; padding: 32px">当前区间暂无动销</td></tr>
          </tbody>
        </table>
      </div>
    </div>

    <div v-if="isOwner" class="two-col">
      <section class="card table-card">
        <div class="head"><h3>滞销排行（近 30 天零动销且有库存）</h3></div>
        <div class="table-wrap">
          <table>
            <thead><tr><th>款号</th><th>品名</th><th style="text-align:right">在库件数</th></tr></thead>
            <tbody>
              <tr v-for="s in slowMoving" :key="s.label">
                <td class="mono">{{ s.label }}</td>
                <td>{{ s.subLabel }}</td>
                <td class="num" style="text-align:right">{{ Number(s.amount || 0) }}</td>
              </tr>
              <tr v-if="!slowMoving.length"><td colspan="3" class="muted" style="text-align:center; padding: 24px">暂无滞销款</td></tr>
            </tbody>
          </table>
        </div>
      </section>

      <section class="card table-card">
        <div class="head"><h3>按供货商销售统计</h3></div>
        <div class="table-wrap">
          <table>
            <thead><tr><th>供货商</th><th style="text-align:right">销量</th><th style="text-align:right">金额</th><th style="text-align:right">毛利</th></tr></thead>
            <tbody>
              <tr v-for="s in bySupplier" :key="s.name">
                <td>{{ s.name }}</td>
                <td class="num" style="text-align:right">{{ s.qty }}</td>
                <td class="num" style="text-align:right">¥{{ money(s.amount) }}</td>
                <td class="num" style="text-align:right">{{ s.profit == null ? '—' : '¥' + money(s.profit) }}</td>
              </tr>
              <tr v-if="!bySupplier.length"><td colspan="4" class="muted" style="text-align:center; padding: 24px">暂无数据</td></tr>
            </tbody>
          </table>
        </div>
      </section>
    </div>

    <div class="card stat">
      <h3>{{ isOwner ? '店员销售业绩' : '我的销售业绩' }}</h3>
      <div class="table-wrap" style="margin-top: 8px">
        <table>
          <thead><tr><th>员工</th><th style="text-align:right">销售件数</th><th style="text-align:right">实收金额</th><th v-if="isOwner" style="text-align:right">毛利贡献</th></tr></thead>
          <tbody>
            <tr v-for="row in team" :key="row.name">
              <td><strong>{{ row.name }}</strong></td>
              <td class="num" style="text-align:right">{{ row.qty }}</td>
              <td class="num" style="text-align:right">¥{{ money(row.amount) }}</td>
              <td v-if="isOwner" class="num" style="text-align:right">{{ row.profit == null ? '—' : '¥' + money(row.profit) }}</td>
            </tr>
            <tr v-if="!team.length"><td :colspan="isOwner ? 4 : 3" class="muted" style="text-align:center; padding: 20px">暂无业绩</td></tr>
          </tbody>
        </table>
      </div>
    </div>
  </div>
</template>

<style scoped>
.rep-wrap { display: grid; gap: 14px }
.bar { padding: 12px 14px; display: flex; justify-content: space-between; align-items: flex-end; gap: 10px; flex-wrap: wrap }
.wrap-row { flex-wrap: wrap; gap: 8px }
label { display: grid; gap: 4px; font-size: 12.5px }
.cards { display: grid; grid-template-columns: repeat(4, 1fr); gap: 12px }
.stat { padding: 16px 18px }
.label { font-size: 12.5px; color: var(--muted) }
.value { font-size: 24px; font-weight: 600; margin: 8px 0 6px; font-family: "Songti SC", Georgia, serif }
.foot { font-size: 12px }
.bars { display: grid; grid-template-columns: repeat(auto-fit, minmax(56px, 1fr)); gap: 10px; align-items: end; padding-top: 8px }
.bar-col { display: grid; gap: 4px; justify-items: center }
.bar-val { font-size: 11.5px; color: var(--ink-2) }
.bar-track { width: 28px; height: 90px; background: #f3ece0; border-radius: 6px; display: flex; align-items: flex-end; overflow: hidden }
.bar-fill { width: 100%; background: var(--accent); border-radius: 6px 6px 0 0 }
.bar-lbl { font-size: 11.5px }
.table-card { overflow: hidden }
.table-wrap { overflow-x: auto }
.head { padding: 14px 16px; border-bottom: 1px solid var(--line); display: flex; justify-content: space-between; align-items: center; gap: 10px; flex-wrap: wrap }
.head h3 { font-size: 16px }
.head p { margin: 4px 0 0; font-size: 12.5px }
.two-col { display: grid; grid-template-columns: repeat(auto-fit, minmax(300px, 1fr)); gap: 14px }
@media (max-width: 1100px) { .cards { grid-template-columns: repeat(2, 1fr) } }
</style>
