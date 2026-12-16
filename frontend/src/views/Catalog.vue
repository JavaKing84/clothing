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
const spus = ref([])
const listKeyword = ref('')
const editing = ref(null)
const coverSpu = ref(null)
const coverImage = ref('')

async function action(work) {
  if (busy.value) return
  busy.value = true
  try { await work() } catch (e) { toast.err(e.message) }
  finally { busy.value = false }
}

async function loadSpus() {
  const res = await api.products({ keyword: listKeyword.value, page: 1, size: 30 })
  spus.value = res.records || []
}

onMounted(() => action(async () => {
  suppliers.value = await api.suppliers()
  await loadSpus()
}))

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
    await loadSpus()
    toast.ok('商品已建档，可在下方绑定吊牌条码或上传款式主图')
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

function openEdit(s) {
  editing.value = {
    spuNo: s.spuNo,
    spuName: s.spuName,
    purchasePrice: s.purchasePrice,
    retailPrice: s.retailPrice,
    specialPrice: s.specialPrice ?? '',
    version: s.version,
  }
}

function savePrice() {
  action(async () => {
    await api.updateProductPrice(editing.value.spuNo, {
      purchasePrice: editing.value.purchasePrice,
      retailPrice: editing.value.retailPrice,
      specialPrice: editing.value.specialPrice === '' ? null : editing.value.specialPrice,
      version: editing.value.version,
    })
    editing.value = null
    await loadSpus()
    toast.ok('价格已更新')
  })
}

async function openCover(s) {
  coverSpu.value = s
  coverImage.value = ''
  try {
    const res = await api.getProductCover(s.spuNo)
    coverImage.value = res.coverImage || ''
  } catch { /* ignore */ }
}

async function pickCover(e) {
  const file = e.target.files?.[0]
  e.target.value = ''
  if (!file || !file.type.startsWith('image/')) return
  const dataUrl = await new Promise((resolve, reject) => {
    const r = new FileReader()
    r.onload = () => resolve(r.result)
    r.onerror = () => reject(new Error('读取失败'))
    r.readAsDataURL(file)
  })
  // 压到长边 1280px
  const img = await new Promise((resolve) => {
    const im = new Image()
    im.onload = () => resolve(im)
    im.src = dataUrl
  })
  const scale = Math.min(1, 1280 / Math.max(img.width, img.height))
  const c = document.createElement('canvas')
  c.width = Math.round(img.width * scale)
  c.height = Math.round(img.height * scale)
  c.getContext('2d').drawImage(img, 0, 0, c.width, c.height)
  coverImage.value = c.toDataURL('image/jpeg', 0.85)
}

function saveCover() {
  action(async () => {
    await api.saveProductCover(coverSpu.value.spuNo, coverImage.value || '')
    toast.ok('款式实拍主图已保存，AI 试衣选款时将自动带出')
    coverSpu.value = null
  })
}
</script>

<template>
  <div class="catalog">
    <form class="card pad" @submit.prevent="saveSupplier">
      <h3>新增供货商</h3>
      <div class="row">
        <input v-model.trim="supplierName" maxlength="80" placeholder="供货商 / 厂牌名称" style="flex: 1" required />
        <button class="btn btn-primary" :disabled="busy">添加供货商</button>
      </div>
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
        <div class="row">
          <input v-model.trim="keyword" placeholder="输入货号搜索 SKU" style="flex: 1" required />
          <button class="btn" :disabled="busy">搜索 SKU</button>
        </div>
      </form>
      <form @submit.prevent="bind">
        <label>选择颜色 / 尺码<select v-model="skuId" required>
          <option value="" disabled>请选择 SKU</option>
          <option v-for="k in found" :value="k.id" :key="k.id">{{ k.spuNo }} · {{ k.color }}/{{ k.size }}</option>
        </select></label>
        <label>吊牌条码<input v-model.trim="barcode" maxlength="64" required /></label>
        <div class="row">
          <button class="btn btn-primary" :disabled="busy">绑定条码</button>
          <button v-if="scanner.available()" type="button" class="btn" :disabled="busy"
                  @click="action(async () => { barcode = await scanner.scan() })">相机</button>
        </div>
      </form>
    </div>

    <div class="card pad">
      <div class="spread" style="margin-bottom: 10px">
        <h3>已建档款式（改价 / 设置 AI 试衣主图）</h3>
        <div class="row">
          <input v-model.trim="listKeyword" placeholder="按货号/品名筛选" @keyup.enter="action(loadSpus)" />
          <button class="btn" @click="action(loadSpus)">筛选</button>
        </div>
      </div>
      <div class="table-wrap">
        <table>
          <thead>
            <tr><th>货号</th><th>品名</th><th>季节/品类</th><th>供货商</th><th>进价</th><th>零售价</th><th>特价</th><th>操作</th></tr>
          </thead>
          <tbody>
            <tr v-for="s in spus" :key="s.id">
              <td class="mono">{{ s.spuNo }}</td>
              <td>{{ s.spuName }}</td>
              <td>{{ s.season }} · {{ s.category }}</td>
              <td>{{ s.supplierName || '—' }}</td>
              <td class="num">¥{{ Number(s.purchasePrice || 0).toFixed(2) }}</td>
              <td class="num">¥{{ Number(s.retailPrice || 0).toFixed(2) }}</td>
              <td class="num">{{ s.specialPrice != null ? '¥' + Number(s.specialPrice).toFixed(2) : '—' }}</td>
              <td class="row">
                <button class="btn" @click="openEdit(s)">改价</button>
                <button class="btn" @click="openCover(s)">试衣主图</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>

    <div v-if="editing" class="mask">
      <form class="card pad modal" @submit.prevent="savePrice">
        <h3>修改价格 · {{ editing.spuNo }} {{ editing.spuName }}</h3>
        <label>进价<input v-model="editing.purchasePrice" type="number" step="0.01" min="0" required /></label>
        <label>零售价<input v-model="editing.retailPrice" type="number" step="0.01" min="0" required /></label>
        <label>特价（留空取消特价）<input v-model="editing.specialPrice" type="number" step="0.01" min="0" /></label>
        <div class="spread" style="margin-top: 12px">
          <button type="button" class="btn" @click="editing = null">取消</button>
          <button class="btn btn-primary" :disabled="busy">保存改价</button>
        </div>
      </form>
    </div>

    <div v-if="coverSpu" class="mask">
      <div class="card pad modal">
        <h3>款式实拍主图 · {{ coverSpu.spuNo }}</h3>
        <p class="muted">设置后，在「AI 试衣」里选择该款即可自动带出服装图，无需每次重传。</p>
        <input type="file" accept="image/*" @change="pickCover" />
        <img v-if="coverImage" :src="coverImage" style="max-width:100%; max-height:280px; border-radius:8px; margin-top:10px" alt="主图预览" />
        <div class="spread" style="margin-top: 12px">
          <button class="btn" @click="coverSpu = null">取消</button>
          <button class="btn btn-primary" :disabled="busy" @click="saveCover">保存主图</button>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.catalog { display:grid;gap:14px;max-width:980px }
.pad { padding:16px }
label { display:grid;gap:4px;margin:8px 0 }
.fields { display:grid;grid-template-columns:repeat(auto-fit,minmax(190px,1fr));gap:0 12px }
.table-wrap { overflow-x:auto }
.mask { position:fixed;inset:0;z-index:40;background:#0007;display:grid;place-items:center;padding:12px }
.modal { width:min(100%, 420px); display:grid; gap:8px }
</style>
