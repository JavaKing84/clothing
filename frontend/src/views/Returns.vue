<script setup>
import { onMounted, ref, watch } from 'vue'
import { api } from '../api'
import { scanner } from '../scanner'
import { toast } from '../toast'

const props = defineProps({ warehouseId: { type: Number, required: true } })
const returnType = ref('RETURN')
const restock = ref(true)
const saleOrderNo = ref('')
const reason = ref('')
const keyword = ref('')
const choices = ref([])
const items = ref([])
const rows = ref([])
const busy = ref(false)

async function load() {
  try {
    rows.value = await api.listReturns(1, 30)
  } catch (e) {
    toast.err(e.message || '加载退换货列表失败')
  }
}

onMounted(load)
watch(() => props.warehouseId, load)

async function resolveInput() {
  const code = keyword.value.trim()
  if (!code) return
  choices.value = []
  try {
    const hit = await api.resolve(code, props.warehouseId)
    if (hit.bound && hit.sku) {
      appendSku(hit.sku, code)
      keyword.value = ''
      return
    }
    choices.value = await api.search(code)
    if (!choices.value.length) toast.err('未找到对应条码或款号')
  } catch (e) {
    toast.err(e.message)
  }
}

async function scanCamera() {
  try {
    const code = await scanner.scan()
    if (code) {
      keyword.value = code
      await resolveInput()
    }
  } catch (e) {
    toast.err(e.message)
  }
}

function appendSku(sku, barcode = '') {
  choices.value = []
  const unitPrice = Number(sku.specialPrice ?? sku.retailPrice ?? 0)
  items.value.push({
    skuId: sku.id,
    barcode: barcode || null,
    label: `${sku.spuNo} · ${sku.spuName} · ${sku.color}/${sku.size}`,
    qty: 1,
    refundAmount: returnType.value === 'EXCHANGE' ? 0 : unitPrice,
  })
}

async function submit() {
  if (!items.value.length || busy.value) return
  busy.value = true
  try {
    const res = await api.createReturn({
      saleOrderNo: saleOrderNo.value.trim() || null,
      warehouseId: props.warehouseId,
      returnType: returnType.value,
      restock: restock.value,
      reason: reason.value.trim() || null,
      items: items.value.map((i) => ({
        barcode: i.barcode,
        skuId: i.skuId,
        qty: Number(i.qty),
        refundAmount: Number(i.refundAmount),
      })),
    })
    toast.ok(`退换货单已登记：${res.orderNo}`)
    items.value = []
    saleOrderNo.value = ''
    reason.value = ''
    await load()
  } catch (e) {
    toast.err(e.message || '提交失败')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="ret-wrap">
    <section class="card pad">
      <h2>退货 / 换货登记</h2>
      <p class="muted">退货回架时自动增加库存并记负收入流水，保证日营业额与毛利账平。</p>
      <div class="row wrap-row">
        <label>类型
          <select v-model="returnType">
            <option value="RETURN">退货退款</option>
            <option value="EXCHANGE">换货</option>
          </select>
        </label>
        <label>原销售单号（选填）<input v-model="saleOrderNo" placeholder="如 SO20261029-000001" /></label>
        <label class="chk"><input type="checkbox" v-model="restock" /> 退货商品回架入库（破损报废请取消勾选）</label>
      </div>

      <form class="row wrap-row" style="margin-top: 10px" @submit.prevent="resolveInput">
        <input v-model="keyword" placeholder="扫吊牌条码 / 输入货号搜款" style="flex:1; min-width: 180px" />
        <button class="btn btn-primary">添加商品</button>
        <button v-if="scanner.available()" type="button" class="btn" @click="scanCamera">相机扫码</button>
      </form>

      <div v-if="choices.length" class="choices">
        <button v-for="sku in choices" :key="sku.id" class="btn" @click="appendSku(sku)">
          {{ sku.spuNo }} · {{ sku.spuName }} · {{ sku.color }}/{{ sku.size }}（¥{{ sku.specialPrice ?? sku.retailPrice }}）
        </button>
      </div>

      <div v-if="items.length" class="table-wrap" style="margin-top: 12px">
        <table>
          <thead>
            <tr><th>商品</th><th>件数</th><th>单件退款额（元）</th><th></th></tr>
          </thead>
          <tbody>
            <tr v-for="(it, idx) in items" :key="idx">
              <td>{{ it.label }}</td>
              <td><input v-model.number="it.qty" type="number" min="1" style="width: 80px" /></td>
              <td><input v-model.number="it.refundAmount" type="number" step="0.01" min="0" style="width: 110px" /></td>
              <td><button class="btn-ghost" @click="items.splice(idx, 1)">移除</button></td>
            </tr>
          </tbody>
        </table>
      </div>

      <div class="row wrap-row" style="margin-top: 12px">
        <input v-model="reason" placeholder="退换货原因（如尺码不合、款式更换）" style="flex: 1; min-width: 200px" />
        <button class="btn btn-accent" :disabled="!items.length || busy" @click="submit">
          {{ busy ? '提交中…' : '确认登记退换货' }}
        </button>
      </div>
    </section>

    <section class="card pad">
      <h3>最近退换货记录</h3>
      <div class="table-wrap" style="margin-top: 10px">
        <table>
          <thead>
            <tr><th>单号</th><th>类型</th><th>数量</th><th>退款金额</th><th>回架</th><th>原因</th><th>操作人</th><th>时间</th></tr>
          </thead>
          <tbody>
            <tr v-for="r in rows" :key="r.orderNo">
              <td class="mono">{{ r.orderNo }}</td>
              <td>{{ r.returnType === 'EXCHANGE' ? '换货' : '退货' }}</td>
              <td class="num">{{ r.qty }}</td>
              <td class="num">¥{{ Number(r.refundAmount || 0).toFixed(2) }}</td>
              <td>{{ r.restock ? '是' : '否' }}</td>
              <td>{{ r.reason || '—' }}</td>
              <td>{{ r.operatorName }}</td>
              <td class="mono muted">{{ (r.createTime || '').slice(5, 16) }}</td>
            </tr>
            <tr v-if="!rows.length"><td colspan="8" class="muted" style="text-align: center; padding: 28px">暂无退换货记录</td></tr>
          </tbody>
        </table>
      </div>
    </section>
  </div>
</template>

<style scoped>
.ret-wrap { display: grid; gap: 14px }
.pad { padding: 16px }
.wrap-row { flex-wrap: wrap; gap: 10px }
label { display: grid; gap: 4px }
.chk { display: flex; align-items: center; gap: 6px; padding-top: 18px }
.choices { display: grid; gap: 6px; margin-top: 8px }
.table-wrap { overflow-x: auto }
</style>
