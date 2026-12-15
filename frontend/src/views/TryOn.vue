<script setup>
import { onMounted, reactive, ref } from 'vue'
import { api } from '../api'
import { toast } from '../toast'

/**
 * AI 试衣：选店内款（或上传服装图）+ 上传模特/顾客照 → 生成试衣效果图。
 *
 * 图片在前端就压到长边 1280、JPEG 0.85：手机原图 4~8MB，
 * 不压缩的话上传慢、后端校验容易超限、模型费 token。
 */
const props = defineProps({ warehouseId: { type: Number, required: true } })

const status = ref({ configured: false, model: '', dailyQuota: 0 })
const busy = ref(false)
const result = ref(null)
const tasks = ref([])
const keyword = ref('')
const found = ref([])
const form = reactive({ spuNo: '', garmentImage: '', modelImage: '', prompt: '' })
const garmentName = ref('')
const modelName = ref('')

const MAX_SIDE = 1280
const MAX_BYTES = 5 * 1024 * 1024

function readFileAsDataUrl(file) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(reader.result)
    reader.onerror = () => reject(new Error('读取文件失败'))
    reader.readAsDataURL(file)
  })
}

/** 压缩：长边超过 MAX_SIDE 就等比缩小，输出 JPEG。失败时退回原图。 */
async function compress(dataUrl) {
  try {
    const img = await new Promise((resolve, reject) => {
      const image = new Image()
      image.onload = () => resolve(image)
      image.onerror = () => reject(new Error('图片无法解析'))
      image.src = dataUrl
    })
    const scale = Math.min(1, MAX_SIDE / Math.max(img.width, img.height))
    const canvas = document.createElement('canvas')
    canvas.width = Math.round(img.width * scale)
    canvas.height = Math.round(img.height * scale)
    canvas.getContext('2d').drawImage(img, 0, 0, canvas.width, canvas.height)
    let out = canvas.toDataURL('image/jpeg', 0.85)
    // 极端情况下压缩后仍超限（超大画布），再降一档质量
    let quality = 0.7
    while (out.length * 0.75 > MAX_BYTES && quality > 0.4) {
      out = canvas.toDataURL('image/jpeg', quality)
      quality -= 0.15
    }
    return out
  } catch {
    return dataUrl
  }
}

async function pickGarment(e) {
  const file = e.target.files?.[0]
  e.target.value = ''
  if (!file) return
  if (!file.type.startsWith('image/')) return toast.err('请选择图片文件')
  garmentName.value = file.name
  form.garmentImage = await compress(await readFileAsDataUrl(file))
  form.spuNo = ''
  found.value = []
}

async function pickModel(e) {
  const file = e.target.files?.[0]
  e.target.value = ''
  if (!file) return
  if (!file.type.startsWith('image/')) return toast.err('请选择图片文件')
  modelName.value = file.name
  form.modelImage = await compress(await readFileAsDataUrl(file))
}

async function findProduct() {
  if (!keyword.value.trim()) return
  found.value = await api.search(keyword.value.trim())
}

function chooseProduct(sku) {
  form.spuNo = sku.spuNo
  found.value = []
  keyword.value = sku.spuNo + ' ' + sku.spuName
  form.garmentImage = ''
  garmentName.value = ''
}

async function generate() {
  if (busy.value) return
  if (!form.modelImage) return toast.err('请先上传模特/顾客照片')
  if (!form.garmentImage && !form.spuNo) return toast.err('请选择店内款或上传服装图')
  busy.value = true
  try {
    const view = await api.tryonCreate({
      spuNo: form.spuNo || null,
      garmentImage: form.garmentImage || null,
      modelImage: form.modelImage,
      prompt: form.prompt || null,
    })
    result.value = view
    toast.ok('试衣图已生成')
    await loadTasks()
  } catch (e) {
    toast.err(e.message)
  } finally {
    busy.value = false
  }
}

async function loadTasks() {
  try {
    const page = await api.tryonTasks(1, 12)
    tasks.value = page.records
  } catch { /* 列表失败不阻塞主流程 */ }
}

async function viewTask(task) {
  try {
    result.value = await api.tryonTask(task.id)
  } catch (e) {
    toast.err(e.message)
  }
}

function download() {
  if (!result.value?.resultImage) return
  const a = document.createElement('a')
  a.href = result.value.resultImage
  a.download = `tryon-${result.value.taskNo || result.value.id || 'result'}.png`
  a.click()
}

onMounted(async () => {
  try { status.value = await api.tryonStatus() } catch { /* 未登录态等 */ }
  await loadTasks()
})
</script>

<template>
  <div class="tryon">
    <p v-if="!status.configured" class="card pad warn" role="alert">
      AI 试衣未配置：请在部署机 .env 填写 AI_TRYON_BASE_URL 与 AI_TRYON_API_KEY 后重启后端。
      当前模型位：{{ status.model }}，每日额度 {{ status.dailyQuota }} 次/人。
    </p>

    <div class="grid">
      <section class="card pad">
        <h3>1 · 选服装</h3>
        <p class="muted">方式 A：搜店内款（货号/品名）</p>
        <div class="row">
          <input v-model.trim="keyword" placeholder="输入货号或品名" @keyup.enter="findProduct" />
          <button class="btn" :disabled="!keyword" @click="findProduct">搜索</button>
        </div>
        <ul v-if="found.length" class="hits">
          <li v-for="sku in found.slice(0, 8)" :key="sku.id">
            <button class="btn-ghost" @click="chooseProduct(sku)">
              {{ sku.spuNo }} · {{ sku.spuName }} · {{ sku.color }}/{{ sku.size }}
            </button>
          </li>
        </ul>
        <p v-if="form.spuNo" class="picked">已选款：{{ form.spuNo }}</p>
        <p class="muted">方式 B：上传服装图（外部款/平铺图）</p>
        <label class="file">
          <input type="file" accept="image/*" @change="pickGarment" />
          <span>{{ garmentName || '选择服装图片' }}</span>
        </label>
        <img v-if="form.garmentImage" :src="form.garmentImage" class="thumb" alt="服装图" />
      </section>

      <section class="card pad">
        <h3>2 · 传模特照</h3>
        <p class="muted">顾客本人照片或内置模特，正面全身/半身效果最好</p>
        <label class="file">
          <input type="file" accept="image/*" @change="pickModel" />
          <span>{{ modelName || '选择模特/顾客照片' }}</span>
        </label>
        <img v-if="form.modelImage" :src="form.modelImage" class="thumb" alt="模特图" />
        <label>提示词（可选）
          <input v-model.trim="form.prompt" maxlength="500" placeholder="如：保持店内暖光背景" />
        </label>
        <button class="btn btn-primary" :disabled="busy || !status.configured" @click="generate">
          {{ busy ? '生成中（约 10~60 秒）…' : '生成试衣图' }}
        </button>
      </section>

      <section class="card pad">
        <h3>3 · 试衣效果</h3>
        <p v-if="!result" class="muted">生成后在这里查看，可下载发给顾客</p>
        <template v-else>
          <img v-if="result.resultImage" :src="result.resultImage" class="result" alt="试衣效果图" />
          <p v-else class="muted">任务 {{ result.taskNo || result.id }} · {{ result.status }}
            <span v-if="result.errorMsg"> · {{ result.errorMsg }}</span></p>
          <div v-if="result.resultImage" class="row">
            <button class="btn" @click="download">下载</button>
            <span class="muted">{{ result.provider }} · {{ Math.round((result.elapsedMs || 0) / 1000) }}s</span>
          </div>
        </template>
      </section>
    </div>

    <section class="card pad">
      <h3>本店试衣记录</h3>
      <p v-if="!tasks.length" class="muted">还没有试衣记录</p>
      <div v-else class="history">
        <button v-for="t in tasks" :key="t.id" class="hist-row" @click="viewTask(t)">
          <span>{{ t.taskNo }}</span>
          <span>{{ t.spuNo || '外部款' }} {{ t.spuName || '' }}</span>
          <span :class="'st st-' + t.status.toLowerCase()">{{ t.status }}</span>
          <span class="muted">{{ t.operatorName }} · {{ new Date(t.createTime).toLocaleString() }}</span>
          <span v-if="t.elapsedMs" class="muted">{{ Math.round(t.elapsedMs / 1000) }}s</span>
        </button>
      </div>
    </section>
  </div>
</template>

<style scoped>
.tryon { display:grid;gap:14px }
.grid { display:grid;grid-template-columns:repeat(auto-fit,minmax(280px,1fr));gap:14px }
.warn { border:1px solid #d97706;background:#fff7ed }
.hits { list-style:none;padding:0;margin:6px 0;display:grid;gap:4px }
.hits button { width:100%;text-align:left }
.picked { font-weight:700 }
.file { display:block;margin:6px 0 }
.file input { display:block;margin-top:4px }
.thumb { max-width:100%;max-height:220px;border-radius:8px;margin-top:8px }
.result { max-width:100%;max-height:520px;border-radius:8px;display:block;margin-bottom:8px }
.history { display:grid;gap:2px }
.hist-row { display:grid;grid-template-columns:170px 1fr 110px 1fr 60px;gap:8px;align-items:center;
  padding:8px;border:0;background:none;text-align:left;border-top:1px solid var(--line);cursor:pointer;font:inherit;color:inherit }
.hist-row:hover { background:var(--accent-soft) }
.st { font-weight:700 }
.st-succeeded { color:#15803d }
.st-failed { color:#b91c1c }
.st-queued, .st-running { color:#a16207 }
@media(max-width:720px) {
  .hist-row { grid-template-columns:1fr 1fr;font-size:13px }
}
</style>