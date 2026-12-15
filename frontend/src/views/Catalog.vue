<script setup>
import { onMounted, reactive, ref } from 'vue'
import { api } from '../api'
import { scanner } from '../scanner'
import { toast } from '../toast'

const suppliers = ref([])
const product = reactive({ spuNo: '', spuName: '', category: '', season: '', supplierId: '',
  purchasePrice: '', retailPrice: '', specialPrice: '', purchaseDate: '', colors: '', sizes: '' })
const supplierName = ref('')
const keyword = ref('')
const found = ref([])
const skuId = ref('')
const barcode = ref('')
const busy = ref(false)

async function action(work) {
  if (busy.value) return
  busy.value = true
  try { await work() } catch (e) { toast.err(e.message) }
  finally { busy.value = false }
}
onMounted(() => action(async () => { suppliers.value = await api.suppliers() }))

function saveSupplier() {
  action(async () => {
    const result = await api.post('/api/v1/catalog/suppliers', { supplierName: supplierName.value })
    supplierName.value = ''
    suppliers.value = await api.suppliers()
    product.supplierId = result.id
    toast.ok('供货商已新增')
  })
}

function saveProduct() {
  action(async () => {
    const split = (value) => [...new Set(value.split(/[,，、]/).map((v) => v.trim()).filter(Boolean))]
    const { spuNo } = await api.post('/api/v1/catalog/products', {
      ...product, colors: split(product.colors), sizes: split(product.sizes),
      specialPrice: product.specialPrice || null, purchaseDate: product.purchaseDate, printBarcode: true,
    })
    keyword.value = spuNo
    await find()
    toast.ok('商品已建档，可在下方绑定吊牌条码')
  })
}

async function find() {
  skuId.value = ''
  found.value = await api.search(keyword.value)
  if (found.value.length === 1) skuId.value = found.value[0].id
}

function bind() {
  action(async () => {
    await api.post('/api/v1/catalog/barcodes', { skuId: Number(skuId.value), barcode: barcode.value })
    barcode.value = ''
    toast.ok('条码已绑定')
  })
}
</script>

<template>
  <div class="catalog">
    <form class="card pad" @submit.prevent="saveSupplier">
      <h3>新增供货商</h3>
      <label>供货商 / 厂牌<input v-model.trim="supplierName" maxlength="80" required /></label>
      <button class="btn btn-primary" :disabled="busy">添加供货商</button>
    </form>
    <form class="card pad" @submit.prevent="saveProduct">
      <h3>新建款式</h3>
      <div class="fields">
        <label>货号<input v-model.trim="product.spuNo" maxlength="32" required /></label>
        <label>品名<input v-model.trim="product.spuName" maxlength="128" required /></label>
        <label>供货商<select v-model="product.supplierId" required>
          <option value="" disabled>请选择</option>
          <option v-for="s in suppliers" :key="s.id" :value="s.id">{{ s.supplierName }}</option>
        </select></label>
        <label>品类<input v-model.trim="product.category" maxlength="32" required /></label>
        <label>季节<input v-model.trim="product.season" maxlength="16" required /></label>
        <label>进货日期<input type="date" v-model="product.purchaseDate" required /></label>
        <label>进价<input v-model="product.purchasePrice" type="number" step="0.01" min="0" required /></label>
        <label>零售价<input v-model="product.retailPrice" type="number" step="0.01" min="0" required /></label>
        <label>特价（选填）<input v-model="product.specialPrice" type="number" step="0.01" min="0" /></label>
        <label>尺码（用逗号分隔）<input v-model.trim="product.sizes" placeholder="S,M,L" required /></label>
        <label>颜色（用逗号分隔）<input v-model.trim="product.colors" placeholder="白色,黑色" required /></label>
      </div>
      <button class="btn btn-primary" :disabled="busy">建档</button>
    </form>
    <div class="card pad">
      <form @submit.prevent="action(find)">
        <h3>绑定已有吊牌条码</h3>
        <label>输入货号<input v-model.trim="keyword" required /></label>
        <button class="btn" :disabled="busy">搜索 SKU</button>
      </form>
      <form @submit.prevent="bind">
        <label>选择颜色 / 尺码<select v-model="skuId" required>
          <option value="" disabled>请选择 SKU</option>
          <option v-for="k in found" :value="k.id" :key="k.id">{{ k.spuNo }} · {{ k.color }}/{{ k.size }}</option>
        </select></label>
        <label>吊牌条码<input v-model.trim="barcode" maxlength="64" required /></label>
        <button class="btn btn-primary" :disabled="busy">绑定条码</button>
        <button v-if="scanner.available()" type="button" class="btn" :disabled="busy"
                @click="action(async () => { barcode = await scanner.scan() })">相机</button>
      </form>
    </div>
  </div>
</template>

<style scoped>
.catalog { display:grid;gap:14px;max-width:850px }
.pad { padding:16px }
label { display:grid;gap:4px;margin:8px 0 }
.fields { display:grid;grid-template-columns:repeat(auto-fit,minmax(190px,1fr));gap:0 12px }
</style>
