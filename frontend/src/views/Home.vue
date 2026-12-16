<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { api, session } from '../api'
import { toast } from '../toast'

const props = defineProps({ warehouseId: { type: Number, required: true } })
const router = useRouter()
const isOwner = computed(() => session.can('report:profit:read'))
const canTryOn = computed(() => session.can('tryon:use'))
const overview = ref(null)
const mySales = ref([])
const alerts = ref([])
const losses = ref([])
const loading = ref(false)

const money = (n) => Number(n || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })

async function load() {
  loading.value = true
  try {
    const reqs = [
      api.alerts(props.warehouseId).then((d) => { alerts.value = d || [] }),
      api.listLoss('OPEN').then((d) => { losses.value = (d || []).filter((x) => x.warehouseId === props.warehouseId) }),
      api.byClerk(props.warehouseId).then((d) => { mySales.value = d || [] }),
    ]
    if (isOwner.value) {
      reqs.push(api.overview(props.warehouseId).then((d) => { overview.value = d }))
    }
    await Promise.all(reqs)
  } catch (e) {
    toast.err(e.message || '看板加载失败')
  } finally {
    loading.value = false
  }
}

onMounted(load)
watch(() => props.warehouseId, load)
</script>

<template>
  <div class="home">
    <section v-if="isOwner && overview" class="cards">
      <div class="card stat">
        <div class="label">今日营业额</div>
        <div class="value num">¥{{ money(overview.todayAmount) }}</div>
        <div class="foot muted">{{ overview.todayQty }} 件 · {{ overview.todayOrders }} 单</div>
      </div>
      <div class="card stat">
        <div class="label">今日毛利（仅店主）</div>
        <div class="value num" style="color: var(--ok)">¥{{ money(overview.todayProfit) }}</div>
        <div class="foot muted">本周 ¥{{ money(overview.weekAmount) }} · 本月 ¥{{ money(overview.monthAmount) }}</div>
      </div>
      <div class="card stat">
        <div class="label">本仓在库总件数</div>
        <div class="value num">{{ overview.stockTotal }} 件</div>
        <div class="foot muted">含已建档各色各码实时汇总</div>
      </div>
      <div class="card stat">
        <div class="label">待补货 / 挂账核查</div>
        <div class="value num" :style="{ color: (alerts.length + losses.length) ? 'var(--accent)' : 'inherit' }">
          {{ alerts.length }} 款 / {{ losses.length }} 笔
        </div>
        <div class="foot muted">安全库存 ≤ 1 件自动进入待补货</div>
      </div>
    </section>

    <section v-else class="cards">
      <div class="card stat">
        <div class="label">今日我的业绩</div>
        <div class="value num">¥{{ money(mySales[0]?.amount) }}</div>
        <div class="foot muted">{{ mySales[0]?.qty || 0 }} 件</div>
      </div>
      <div class="card stat">
        <div class="label">待补货预警</div>
        <div class="value num" :style="{ color: alerts.length ? 'var(--accent)' : 'inherit' }">{{ alerts.length }} 款</div>
        <div class="foot muted">低库存尺码颜色</div>
      </div>
      <div class="card stat">
        <div class="label">实物找不到挂账</div>
        <div class="value num">{{ losses.length }} 笔</div>
        <div class="foot muted">待核实款号</div>
      </div>
    </section>

    <section class="card pad">
      <div class="spread" style="margin-bottom: 12px">
        <h3>快捷工作台</h3>
        <button class="btn" :disabled="loading" @click="load">{{ loading ? '刷新中…' : '刷新数据' }}</button>
      </div>
      <div class="quick-grid">
        <button class="quick btn-accent" @click="router.push('/sale')">
          <strong>扫码开单卖货</strong>
          <small>扫吊牌自动减库存 · 实收记账</small>
        </button>
        <button class="quick" @click="router.push('/inbound')">
          <strong>扫码进货入库</strong>
          <small>逐件 / 整箱入库 · 支持撤销</small>
        </button>
        <button class="quick" @click="router.push('/stock')">
          <strong>查库存矩阵</strong>
          <small>款号 · 尺码 × 颜色一眼看清</small>
        </button>
        <button v-if="canTryOn" class="quick" @click="router.push('/tryon')">
          <strong>AI 虚拟试衣</strong>
          <small>选店内款 + 顾客照出效果图</small>
        </button>
        <button class="quick" @click="router.push('/stocktake')">
          <strong>扫码盘点 / 挂账</strong>
          <small>自动比对账面与实盘差异</small>
        </button>
        <button class="quick" @click="router.push('/returns')">
          <strong>退换货登记</strong>
          <small>退货回架与退款负收入留痕</small>
        </button>
        <button class="quick" @click="router.push('/transfer')">
          <strong>两店调拨</strong>
          <small>一出一入同事务完成</small>
        </button>
      </div>
    </section>

    <div class="two-col">
      <section class="card pad">
        <div class="spread" style="margin-bottom: 10px">
          <h3>待补货清单 <span v-if="alerts.length" class="pill pill-accent">{{ alerts.length }}</span></h3>
          <router-link to="/stock" class="muted">去库存矩阵 →</router-link>
        </div>
        <p v-if="!alerts.length" class="muted">当前仓库暂无低库存预警（阈值 ≤ 1 件）。</p>
        <div v-else class="table-wrap">
          <table>
            <thead>
              <tr><th>款号</th><th>品名</th><th>颜色 / 尺码</th><th style="text-align:right">余量</th></tr>
            </thead>
            <tbody>
              <tr v-for="a in alerts.slice(0, 15)" :key="a.skuId" style="cursor: pointer"
                  @click="router.push({ path: '/stock', query: { keyword: a.spuNo } })">
                <td class="mono" style="text-decoration: underline">{{ a.spuNo }}</td>
                <td>{{ a.spuName }}</td>
                <td>{{ a.color }} / {{ a.size }}</td>
                <td class="num" style="text-align:right; color: var(--accent); font-weight:700">{{ a.quantity }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <section class="card pad">
        <div class="spread" style="margin-bottom: 10px">
          <h3>待核查挂账 <span v-if="losses.length" class="pill pill-warn">{{ losses.length }}</span></h3>
          <router-link to="/stocktake" class="muted">去盘点挂账 →</router-link>
        </div>
        <p v-if="!losses.length" class="muted">暂无挂账记录，实物账面一致。</p>
        <div v-else class="loss-list">
          <div v-for="c in losses.slice(0, 8)" :key="c.caseNo" class="loss-row">
            <div>
              <strong>{{ c.spuNo }} · {{ c.spuName }}</strong>
              <div class="muted">{{ c.color }}/{{ c.size }} × {{ c.qty }} 件 · {{ c.reason || '实物未找到' }}</div>
            </div>
            <span class="mono muted">{{ c.caseNo }}</span>
          </div>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.home { display: grid; gap: 16px }
.pad { padding: 16px }
.cards { display: grid; grid-template-columns: repeat(auto-fit, minmax(210px, 1fr)); gap: 12px }
.stat { padding: 14px 16px }
.label { font-size: 12.5px; color: var(--muted) }
.value { font-size: 24px; font-weight: 600; margin: 8px 0 4px; font-family: "Songti SC", Georgia, serif }
.foot { font-size: 12px }
.quick-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(175px, 1fr)); gap: 10px }
.quick {
  display: grid; gap: 4px; text-align: left; padding: 14px; border: 1px solid var(--line);
  background: #fbf7ef; color: var(--ink);
}
.quick.btn-accent { background: var(--accent); color: #fff; border-color: var(--accent) }
.quick.btn-accent small { color: rgba(255, 255, 255, 0.86) }
.quick small { color: var(--muted); font-size: 12px }
.two-col { display: grid; grid-template-columns: repeat(auto-fit, minmax(300px, 1fr)); gap: 14px }
.table-wrap { overflow-x: auto; max-height: 360px }
.loss-list { display: grid; gap: 8px }
.loss-row { display: flex; justify-content: space-between; gap: 8px; padding: 8px 0; border-top: 1px solid var(--line) }
</style>
