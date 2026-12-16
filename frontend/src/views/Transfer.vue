<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { api } from '../api'
import { scanner } from '../scanner'
import { toast } from '../toast'

const props = defineProps({
  warehouseId: { type: Number, required: true },
  warehouses: { type: Array, default: () => [] },
})

const fromId = ref(props.warehouseId)
const toId = ref(null)
const keyword = ref('')
const choices = ref([])
const items = ref([])
const remark = ref('')
const rows = ref([])
const busy = ref(false)

const warehouseName = (id) => props.warehouses.find((w) => w.id === id)?.warehouseName || `仓库 ${id}`

function initTarget() {
  fromId.value = props.warehouseId
  const other = props.warehouses.find((w) => w.id !== fromId.value)
  toId.value = other?.id ?? null
}

async function load() {
  try {
    rows.value = await api.listTransfers(1, 30)
  } catch (e) {
    toast.err(e.message || '加载调拨单失败')
  }
}

onMounted(() => { initTarget(); load() })
watch(() => [props.warehouseId, props.warehouses], () => { initTarget(); load() })

const canSubmit = computed(() => items.value.length > 0 && fromId.value && toId.value && fromId.value !== toId.value && !busy.value)

async function resolveInput() {
  const code = keyword.value.trim()
  if (!code) return
  choices.value = []
  try {
    const hit = await api.resolve(code, fromId.value)
    if (hit.bound && hit.sku) {
      appendSku(hit.sku, code, hit.stockQty)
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

function appendSku(sku, barcode = '', stockQty = null) {
  choices.value = []
  const existing = items.value.find((i) => i.skuId === sku.id)
  if (existing) {
    existing.qty++
    return
  }
  items.value.push({
    skuId: sku.id,
    barcode: barcode || null,
    label: `${sku.spuNo} · ${sku.spuName} · ${sku.color}/${sku.size}`,
    stockQty,
    qty: 1,
  })
}

function swap() {
  const tmp = fromId.value
  fromId.value = toId.value
  toId.value = tmp
}

async function submit() {
  if (!canSubmit.value) return
  busy.value = true
  try {
    const res = await api.createTransfer({
      fromWarehouseId: Number(fromId.value),
      toWarehouseId: Number(toId.value),
      remark: remark.value.trim() || null,
      items: items.value.map((i) => ({ barcode: i.barcode, skuId: i.skuId, qty: Number(i.qty) })),
    })
    toast.ok(`调拨完成：${res.orderNo}`)
    items.value = []
    remark.value = ''
    await load()
  } catch (e) {
    toast.err(e.message || '调拨失败')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="tf-wrap">
    <section class="card pad">
      <h2>两店库存调拨</h2>
      <p class="muted">全序加锁，同事务完成「调出仓扣减 + 调入仓增加」，两店同时对调也不会死锁。</p>
      <div class="row wrap-row" style="margin-top: 10px">
        <label>调出门店
          <select v-model="fromId">
            <option v-for="w in warehouses" :key="w.id" :value="w.id">{{ w.warehouseName }}</option>
          </select>
        </label>
        <button type="button" class="btn" style="margin-top: 18px" @click="swap">⇄ 对调</button>
        <label>调入门店
          <select v-model="toId">
            <option v-for="w in warehouses" :key="w.id" :value="w.id">{{ w.warehouseName }}</option>
          </select>
        </label>
      </div>

      <form class="row wrap-row" style="margin-top: 12px" @submit.prevent="resolveInput">
        <input v-model="keyword" placeholder="扫吊牌条码 / 输入货号搜款" style="flex:1; min-width: 180px" />
        <button class="btn btn-primary">添加调拨商品</button>
        <button v-if="scanner.available()" type="button" class="btn" @click="scanCamera">相机扫码</button>
      </form>

      <div v-if="choices.length" class="choices">
        <button v-for="sku in choices" :key="sku.id" class="btn" @click="appendSku(sku)">
          {{ sku.spuNo }} · {{ sku.spuName }} · {{ sku.color }}/{{ sku.size }}
        </button>
      </div>

      <div v-if="items.length" class="table-wrap" style="margin-top: 12px">
        <table>
          <thead>
            <tr><th>商品</th><th>调出仓余量</th><th>调拨件数</th><th></th></tr>
          </thead>
          <tbody>
            <tr v-for="(it, idx) in items" :key="it.skuId">
              <td>{{ it.label }}</td>
              <td class="num muted">{{ it.stockQty ?? '—' }}</td>
              <td><input v-model.number="it.qty" type="number" min="1" style="width: 85px" /></td>
              <td><button class="btn-ghost" @click="items.splice(idx, 1)">移除</button></td>
            </tr>
          </tbody>
        </table>
      </div>

      <div class="row wrap-row" style="margin-top: 12px">
        <input v-model="remark" placeholder="调拨备注（如分店缺 M 码补货）" style="flex: 1; min-width: 200px" />
        <button class="btn btn-accent" :disabled="!canSubmit" @click="submit">
          {{ busy ? '调拨中…' : '确认执行调拨' }}
        </button>
      </div>
    </section>

    <section class="card pad">
      <h3>调拨历史单据</h3>
      <div class="table-wrap" style="margin-top: 10px">
        <table>
          <thead>
            <tr><th>调拨单号</th><th>调出 → 调入</th><th>总件数</th><th>状态</th><th>备注</th><th>操作人</th><th>时间</th></tr>
          </thead>
          <tbody>
            <tr v-for="r in rows" :key="r.orderNo">
              <td class="mono">{{ r.orderNo }}</td>
              <td>{{ warehouseName(r.fromWarehouseId) }} → {{ warehouseName(r.toWarehouseId) }}</td>
              <td class="num">{{ r.qty }}</td>
              <td><span class="pill pill-ok">{{ r.status }}</span></td>
              <td>{{ r.remark || '—' }}</td>
              <td>{{ r.operatorName }}</td>
              <td class="mono muted">{{ (r.createTime || '').slice(5, 16) }}</td>
            </tr>
            <tr v-if="!rows.length"><td colspan="7" class="muted" style="text-align: center; padding: 28px">暂无调拨记录</td></tr>
          </tbody>
        </table>
      </div>
    </section>
  </div>
</template>

<style scoped>
.tf-wrap { display: grid; gap: 14px }
.pad { padding: 16px }
.wrap-row { flex-wrap: wrap; gap: 10px }
label { display: grid; gap: 4px }
.choices { display: grid; gap: 6px; margin-top: 8px }
.table-wrap { overflow-x: auto }
</style>
