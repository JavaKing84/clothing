<script setup>
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api, session } from '../api'
import { toast } from '../toast'

const props = defineProps({
  warehouseId: { type: Number, default: 1 },
  warehouses: { type: Array, default: () => [] },
})
const route = useRoute()
const router = useRouter()
const type = route.params.type
const no = route.params.no
const paper = ref(type === 'sale' ? '58mm' : 'a4')
const doc = ref(null)
const diffs = ref([])
const loading = ref(true)
const canSeeCost = session.can('stock:cost:read')

const payLabels = { CASH: '现金', WECHAT: '微信', ALIPAY: '支付宝', CARD: '银行卡' }
const money = (n) => Number(n || 0).toFixed(2)
const warehouseName = (id) => props.warehouses.find((w) => w.id === id)?.warehouseName || `仓库 ${id}`

onMounted(async () => {
  try {
    if (type === 'sale') {
      doc.value = await api.saleReceipt(no)
    } else if (type === 'inbound') {
      doc.value = await api.inboundDetail(no)
    } else if (type === 'stocktake') {
      const [task, d] = await Promise.all([api.stocktakeDetail(no), api.stocktakeDiff(no)])
      doc.value = task
      diffs.value = d || []
    }
  } catch (e) {
    toast.err(e.message || '加载打印单据失败')
  } finally {
    loading.value = false
  }
})

function doPrint() {
  window.print()
}
</script>

<template>
  <div class="print-page">
    <div class="bar no-print">
      <button class="btn" @click="router.back()">← 返回</button>
      <div class="row">
        <button class="btn" :class="{ 'btn-primary': paper === '58mm' }" @click="paper = '58mm'">58mm 小票</button>
        <button class="btn" :class="{ 'btn-primary': paper === 'a4' }" @click="paper = 'a4'">A4 单据</button>
        <button class="btn btn-accent" :disabled="!doc" @click="doPrint">立即打印</button>
      </div>
    </div>

    <div v-if="loading" class="card pad">正在加载单据…</div>

    <div v-else-if="doc" class="sheet card" :class="'paper-' + paper">
      <div class="hdr">
        <h2>{{ session.user?.shopName || '衣恋时尚女装' }}</h2>
        <div class="sub">
          {{ type === 'sale' ? '销售小票' : type === 'inbound' ? '进货入库单' : '库存盘点表' }}
        </div>
      </div>

      <template v-if="type === 'sale'">
        <div class="meta">
          <div>单号：{{ doc.orderNo }}</div>
          <div>导购：{{ doc.operatorName }}</div>
          <div>时间：{{ (doc.checkoutTime || '').replace('T', ' ').slice(0, 19) }}</div>
          <div v-if="doc.customerName || doc.customerPhone">
            顾客：{{ doc.customerName || '散客' }} {{ doc.customerPhone || '' }}
          </div>
        </div>
        <table class="ptable">
          <thead>
            <tr><th>款号 / 品名</th><th>色码</th><th class="r">数量</th><th class="r">小计</th></tr>
          </thead>
          <tbody>
            <tr v-for="(l, idx) in doc.lines" :key="idx">
              <td>{{ l.spuName }}<div class="mono muted">{{ l.spuNo }}</div></td>
              <td>{{ l.color }}/{{ l.size }}</td>
              <td class="r num">{{ l.qty }}</td>
              <td class="r num">¥{{ money(l.lineAmount) }}</td>
            </tr>
          </tbody>
        </table>
        <div class="summary">
          <div>件数合计：{{ doc.totalQty }} 件</div>
          <div>吊牌合计：¥{{ money(doc.tagAmount) }}</div>
          <div v-if="Number(doc.discountAmount || 0) > 0">优惠抹零：-¥{{ money(doc.discountAmount) }}</div>
          <div class="big">实收金额（{{ payLabels[doc.payType] || doc.payType }}）：¥{{ money(doc.receivedAmount) }}</div>
          <div v-if="doc.remark" class="muted">备注：{{ doc.remark }}</div>
        </div>
        <div class="foot">感谢惠顾，离柜请核对衣物及吊牌，七日内凭小票可退换。</div>
      </template>

      <template v-else-if="type === 'inbound'">
        <div class="meta">
          <div>入库单号：{{ doc.orderNo }}</div>
          <div>仓库：{{ warehouseName(doc.warehouseId) }} · 供货商：{{ doc.supplierName }}</div>
          <div>操作人：{{ doc.operatorName }} · 状态：{{ doc.status }}</div>
          <div>时间：{{ (doc.submitTime || doc.createTime || '').replace('T', ' ').slice(0, 19) }}</div>
        </div>
        <table class="ptable">
          <thead>
            <tr>
              <th>款号 / 品名</th><th>色码</th><th>条码</th><th class="r">数量</th>
              <th v-if="canSeeCost" class="r">单价</th><th v-if="canSeeCost" class="r">金额</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="l in doc.items" :key="l.id">
              <td>{{ l.spuName }}<div class="mono muted">{{ l.spuNo }}</div></td>
              <td>{{ l.color }}/{{ l.size }}</td>
              <td class="mono">{{ l.barcode }}</td>
              <td class="r num">{{ l.qty }}</td>
              <td v-if="canSeeCost" class="r num">¥{{ money(l.purchasePrice) }}</td>
              <td v-if="canSeeCost" class="r num">¥{{ money(Number(l.purchasePrice || 0) * Number(l.qty || 0)) }}</td>
            </tr>
          </tbody>
        </table>
        <div class="summary">
          <div>入库总件数：{{ doc.totalQty }} 件</div>
          <div v-if="canSeeCost && doc.totalCost != null" class="big">进货总成本：¥{{ money(doc.totalCost) }}</div>
          <div v-if="doc.remark" class="muted">备注：{{ doc.remark }}</div>
        </div>
      </template>

      <template v-else>
        <div class="meta">
          <div>盘点单号：{{ doc.taskNo }}</div>
          <div>状态：{{ doc.status === 'DOING' ? '盘点中' : '已完成' }} · 盘点人：{{ doc.operatorName }}</div>
          <div>已扫 {{ doc.scannedItems }} / {{ doc.totalItems }} 项 · 差异 {{ doc.diffItems }} 项</div>
        </div>
        <table class="ptable">
          <thead>
            <tr><th>款号</th><th>品名</th><th>色码</th><th class="r">账面</th><th class="r">实盘</th><th class="r">差异</th></tr>
          </thead>
          <tbody>
            <tr v-for="d in diffs" :key="d.skuId">
              <td class="mono">{{ d.spuNo }}</td>
              <td>{{ d.spuName }}</td>
              <td>{{ d.color }}/{{ d.size }}</td>
              <td class="r num">{{ d.bookQty }}</td>
              <td class="r num">{{ d.actualQty }}</td>
              <td class="r num">{{ d.actualQty - d.bookQty > 0 ? '+' : '' }}{{ d.actualQty - d.bookQty }}</td>
            </tr>
            <tr v-if="!diffs.length"><td colspan="6" style="text-align:center">本次盘点无差异</td></tr>
          </tbody>
        </table>
      </template>
    </div>
  </div>
</template>

<style scoped>
.print-page { padding: 16px; display: grid; gap: 14px; justify-items: center }
.bar { width: min(100%, 760px); display: flex; justify-content: space-between; align-items: center; gap: 10px; flex-wrap: wrap }
.sheet { padding: 20px; background: #fff; color: #000 }
.paper-58mm { width: 320px; font-size: 12px; padding: 12px }
.paper-a4 { width: min(100%, 760px); font-size: 13.5px }
.hdr { text-align: center; border-bottom: 1px dashed #999; padding-bottom: 10px; margin-bottom: 10px }
.sub { font-size: 14px; margin-top: 4px; font-weight: 600 }
.meta { display: grid; gap: 4px; margin-bottom: 10px; font-size: 12.5px }
.ptable { width: 100%; border-collapse: collapse }
.ptable th, .ptable td { padding: 6px 4px; border-bottom: 1px solid #ddd; white-space: normal }
.ptable th { position: static; background: #f8f8f8; color: #333 }
.r { text-align: right }
.summary { margin-top: 12px; border-top: 1px dashed #999; padding-top: 10px; display: grid; gap: 4px; text-align: right }
.big { font-size: 16px; font-weight: 700 }
.foot { margin-top: 14px; text-align: center; font-size: 11.5px; color: #555 }

@media print {
  .no-print { display: none !important }
  .print-page { padding: 0 }
  .sheet { border: 0; box-shadow: none; width: 100%; max-width: none }
}
</style>
