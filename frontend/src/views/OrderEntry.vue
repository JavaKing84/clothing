<script setup>
import { computed, nextTick, onMounted, ref } from 'vue'
import { api, OfflineError, session } from '../api'
import { enqueue, flush } from '../order-queue'
import { scanner } from '../scanner'
import { toast } from '../toast'

const props = defineProps({ warehouseId: { type: Number, required: true }, kind: { type: String, required: true } })
const inbound = computed(() => props.kind === 'inbound')
const canSeeCost = computed(() => session.can('stock:cost:read'))
const barcode = ref('')
const quantity = ref(1)
const barcodeEl = ref(null)
const lines = ref([])
const choices = ref([])
const candidate = ref(null)
const busy = ref(false)
const saving = ref(false)
const suppliers = ref([])
const supplierId = ref(null)
const price = ref('')
const lookupError = ref('')
const showPay = ref(false)
const receivedAmount = ref('')
const payType = ref('WECHAT')
const remark = ref('')
const invoice = ref('')
const customerName = ref('')
const customerPhone = ref('')
const qty = computed(() => lines.value.reduce((sum, line) => sum + line.qty, 0))
const money = computed(() => lines.value.some((line) => line.amount == null) ? null :
  (lines.value.reduce((sum, line) => sum + Math.round(Number(line.amount) * 100) * line.qty, 0) / 100).toFixed(2))

onMounted(async () => {
  barcodeEl.value?.focus()
  if (!inbound.value) return
  const key = `yl.supplier-options.${session.user?.shopId}.${session.user?.id}`
  try {
    suppliers.value = JSON.parse(localStorage.getItem(key) || '[]')
    const list = await api.suppliers()
    suppliers.value = list.map(({ id, supplierName }) => ({ id, supplierName }))
    localStorage.setItem(key, JSON.stringify(suppliers.value))
  } catch (e) {
    if (!suppliers.value.length) lookupError.value = '请联网加载供货商；首次使用需先建档'
  }
  if (suppliers.value.length === 1) supplierId.value = suppliers.value[0].id
})

function selectSku(sku, stockQty = null, code = '') {
  choices.value = []
  candidate.value = {
    skuId: sku?.id ?? null, label: sku ? `${sku.spuNo} · ${sku.spuName} · ${sku.color}/${sku.size}` : code,
    barcode: sku ? null : code, stockQty,
    amount: sku ? (sku.specialPrice ?? sku.retailPrice) : null,
  }
  price.value = sku?.purchasePrice ?? ''
}

async function resolve() {
  const code = barcode.value.trim()
  if (!code || busy.value || candidate.value || showPay.value) return
  if (code.length > 64) { lookupError.value = '条码或货号最多 64 个字符'; return }
  busy.value = true
  choices.value = []
  lookupError.value = ''
  try {
    const hit = await api.resolve(code, props.warehouseId)
    if (hit.bound) selectSku(hit.sku, hit.stockQty)
    else {
      choices.value = await api.search(code)
      if (!choices.value.length) lookupError.value = '条码未建档。可输入货号选颜色和尺码，或请店主到「商品建档」绑定条码。'
    }
  } catch (e) {
    if (e instanceof OfflineError) selectSku(null, null, code)
    else lookupError.value = e.message
  } finally {
    busy.value = false
  }
}

async function camera() {
  if (busy.value || candidate.value) return
  busy.value = true
  let code
  try {
    code = await scanner.scan()
  } catch (e) {
    toast.err('相机扫描未完成，可检查权限后重试，或改用条码输入')
  } finally {
    busy.value = false
  }
  if (code) { barcode.value = code; await resolve() }
}

async function add() {
  const line = candidate.value
  const count = Number(quantity.value)
  if (!line || !Number.isInteger(count) || count < 1 || count > 2000 || lines.value.length >= 200) {
    toast.err('单次录入 1–2000 件，每单最多 200 次扫码')
    return
  }
  let unitCost = null
  if (inbound.value && canSeeCost.value && price.value !== '') {
    unitCost = Number(price.value)
    if (!Number.isFinite(unitCost) || unitCost < 0 || unitCost > 999999.99
        || !/^\d+(\.\d{1,2})?$/.test(String(price.value))) {
      toast.err('进价需为非负金额，最多两位小数')
      return
    }
  }
  lines.value.push({ ...line, qty: inbound.value ? count : 1, purchasePrice: unitCost })
  candidate.value = null
  barcode.value = ''
  quantity.value = 1
  await nextTick()
  barcodeEl.value?.focus()
}

function beginSubmit() {
  if (inbound.value) { submit(); return }
  if (!lines.value.length || saving.value) return
  // 实收要求人工确认，未知价格也不会默认为 0。
  receivedAmount.value = ''
  showPay.value = true
}

async function submit() {
  if (!lines.value.length || saving.value) return
  let body = { warehouseId: props.warehouseId, lines: lines.value.map(({ barcode, skuId, qty, purchasePrice }) =>
    ({ barcode, skuId, qty, purchasePrice })) }
  if (inbound.value) {
    if (!supplierId.value) { toast.err('请选择供货商'); return }
    body = { ...body, supplierId: Number(supplierId.value),
      remark: [invoice.value ? `供货单号：${invoice.value}` : '', remark.value].filter(Boolean).join('；') }
  } else {
    if (!/^\d+(\.\d{1,2})?$/.test(String(receivedAmount.value)) || Number(receivedAmount.value) > 9999999.99) {
      toast.err('请手工填写实收金额，最多两位小数')
      return
    }
    body = { ...body, receivedAmount: receivedAmount.value, payType: payType.value,
      customerName: customerName.value || null, customerPhone: customerPhone.value || null, remark: remark.value }
  }
  saving.value = true
  try {
    await enqueue(props.kind, body)
    lines.value = []
    showPay.value = false
    remark.value = ''
    invoice.value = ''
    customerName.value = ''
    customerPhone.value = ''
    toast.info('已在本机保存，到账结果请看「单据同步」')
    flush().catch(() => toast.err('暂未同步，单据仍保存在本机'))
  } catch (e) {
    toast.err('本机未保存，请保留当前页面并重试：' + e.message)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <div class="entry">
    <section class="card pad">
      <h2>{{ inbound ? '扫吊牌入库' : '扫吊牌出库' }}</h2>
      <p class="muted">扫码枪回车识别；扫码失败可输入货号后选择尺码、颜色。</p>
      <form class="row scan" @submit.prevent="resolve">
        <input ref="barcodeEl" v-model="barcode" maxlength="64" placeholder="条码 / 货号" autocomplete="off"
               :disabled="busy || !!candidate || showPay" />
        <button class="btn btn-primary" :disabled="busy || !!candidate || showPay">识别</button>
        <button v-if="scanner.available()" type="button" class="btn" :disabled="busy || !!candidate || showPay"
                @click="camera">相机</button>
      </form>
      <p v-if="lookupError" role="alert" class="muted">{{ lookupError }}</p>
      <div v-if="choices.length" class="choices">
        <button v-for="sku in choices" :key="sku.id" class="btn" @click="selectSku(sku)">
          {{ sku.spuNo }} · {{ sku.spuName }} · {{ sku.color }}/{{ sku.size }}
        </button>
      </div>
      <div v-if="candidate" class="choice">
        <strong>{{ candidate.label }}</strong>
        <p v-if="candidate.stockQty != null">账面剩余：{{ candidate.stockQty }} 件</p>
        <p v-if="!candidate.skuId">当前无法联网校验条码，正式库存以补传结果为准。</p>
        <label v-if="inbound">数量（整箱填箱内件数）<input v-model.number="quantity" type="number" min="1" max="2000" /></label>
        <label v-if="inbound && canSeeCost">本批单件进价（留空使用商品进价）
          <input v-model="price" inputmode="decimal" />
        </label>
        <div class="row">
          <button class="btn" @click="candidate = null">取消</button>
          <button class="btn btn-primary" @click="add">{{ inbound ? '确认加入入库单' : '确认这件商品' }}</button>
        </div>
      </div>
    </section>
    <section class="card pad">
      <div class="spread">
        <h3>本单 {{ qty }} 件</h3>
        <button class="btn" :disabled="!qty || saving || showPay" @click="lines.pop()">撤销上一扫</button>
      </div>
      <ul class="lines">
        <li v-for="(line, index) in lines" :key="index" class="spread">
          <span>{{ line.label }} × {{ line.qty }}</span>
          <button class="btn-ghost" :disabled="saving || showPay" @click="lines.splice(index, 1)">移除</button>
        </li>
      </ul>
      <p v-if="!qty" class="muted">还没有明细</p>
      <template v-if="inbound">
        <label>供货商
          <select v-model="supplierId"><option :value="null" disabled>请选择</option>
            <option v-for="supplier in suppliers" :key="supplier.id" :value="supplier.id">{{ supplier.supplierName }}</option>
          </select>
        </label>
        <label>供货单号（选填）<input v-model.trim="invoice" maxlength="80" /></label>
        <label>备注<input v-model.trim="remark" maxlength="160" /></label>
      </template>
      <span v-else-if="money != null">吊牌合计 ¥{{ money }}</span>
      <button class="btn btn-accent submit" :disabled="!qty || saving || !!candidate || showPay"
              @click="beginSubmit">{{ inbound ? '确认提交入库' : '填写实收并出库' }}</button>
      <p class="muted">确认整单后才过账，库存以服务器回执为准。</p>
    </section>
    <section v-if="showPay" class="mask">
      <form class="card pad pay" @submit.prevent="submit">
        <h3>确认出库</h3>
        <p v-if="money != null">吊牌合计：¥{{ money }}</p>
        <label>实收金额<input v-model.trim="receivedAmount" required inputmode="decimal" /></label>
        <label>支付方式<select v-model="payType">
          <option value="WECHAT">微信</option><option value="ALIPAY">支付宝</option>
          <option value="CASH">现金</option><option value="CARD">银行卡</option>
        </select></label>
        <label>客户姓名（选填）<input v-model.trim="customerName" maxlength="32" /></label>
        <label>客户电话（选填）<input v-model.trim="customerPhone" maxlength="20" inputmode="tel" /></label>
        <label>备注<input v-model.trim="remark" maxlength="255" /></label>
        <div class="spread"><button type="button" :disabled="saving" class="btn" @click="showPay = false">返回</button>
          <button class="btn btn-accent" :disabled="saving">确认实收与出库</button></div>
      </form>
    </section>
  </div>
</template>

<style scoped>
.entry { display:grid;grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);gap:16px;align-items:start }
.pad { padding:16px }
.scan { flex-wrap:wrap }
.scan input { flex:1;min-width:130px }
.choice { border:1px solid var(--line);padding:12px;margin-top:12px;border-radius:8px }
.choices,.lines { display:grid;gap:8px;padding:0 }
.lines li { border-top:1px solid var(--line);padding:6px 0 }
label { display:grid;gap:4px;margin:10px 0 }
.submit { margin:12px 0 0;display:block }
.mask { position:fixed;inset:0;z-index:40;background:#0007;display:grid;place-items:center;padding:12px;overflow:auto }
.pay { width:min(100%,420px);max-height:95dvh;overflow:auto }
@media(max-width:780px) { .entry { grid-template-columns:1fr } }
</style>
