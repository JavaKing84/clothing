<script setup>
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api, session } from '../api'
import { toast } from '../toast'

const props = defineProps({ warehouseId: { type: Number, required: true } })
const route = useRoute()
const router = useRouter()
const compareMode = ref(false)

const status = ref({ configured: false, realAiConfigured: false, mode: 'DISABLED', model: '', dailyQuota: 20, usedToday: 0 })
const busy = ref(false)
const polling = ref(false)
const result = ref(null)
const tasks = ref([])
const keyword = ref('')
const found = ref([])
const spuStockRows = ref([])
const spuStockColors = ref([])
const hasCover = ref(false)
const canWriteCatalog = computed(() => session.can('catalog:write'))

const form = reactive({
  spuNo: '',
  garmentImage: '',
  modelImage: '',
  modelSource: 'UPLOAD',
  prompt: '',
  saveCover: false,
})
const garmentName = ref('')
const modelName = ref('')

const SCENE_PRESETS = ['保持店内暖光镜前试穿', '自然街拍阳光感', '通勤知性简洁背景', '度假风柔和滤镜']

const BUILTIN_MODELS = [
  { id: 'slim', name: '标准身材 · 暖光试衣间', skin: '#f5d0b5', hair: '#2c1e16', bg1: '#fbf3e8', bg2: '#e9dcc8', shoulder: 64, waist: 42, hip: 60 },
  { id: 'casual', name: '甜美娇小 · 自然日系', skin: '#fae0cb', hair: '#4a3123', bg1: '#f5efe6', bg2: '#e4d5c3', shoulder: 58, waist: 40, hip: 56 },
  { id: 'tall', name: '高挑御姐 · 极简白棚', skin: '#f0c5a5', hair: '#1d1b1a', bg1: '#f8f8f6', bg2: '#e5e3de', shoulder: 68, waist: 44, hip: 64 },
]

function buildBuiltinModelImage(preset) {
  const w = 480
  const h = 720
  const c = document.createElement('canvas')
  c.width = w
  c.height = h
  const ctx = c.getContext('2d')
  const grad = ctx.createLinearGradient(0, 0, 0, h)
  grad.addColorStop(0, preset.bg1)
  grad.addColorStop(1, preset.bg2)
  ctx.fillStyle = grad
  ctx.fillRect(0, 0, w, h)

  // 地面柔和阴影
  ctx.fillStyle = 'rgba(0,0,0,0.06)'
  ctx.beginPath()
  ctx.ellipse(w / 2, 650, 95, 16, 0, 0, Math.PI * 2)
  ctx.fill()

  // 头部与头发
  ctx.fillStyle = preset.hair
  ctx.beginPath()
  ctx.ellipse(w / 2, 130, 38, 46, 0, 0, Math.PI * 2)
  ctx.fill()

  ctx.fillStyle = preset.skin
  ctx.beginPath()
  ctx.ellipse(w / 2, 132, 26, 33, 0, 0, Math.PI * 2)
  ctx.fill()
  // 颈部
  ctx.fillRect(w / 2 - 9, 160, 18, 28)

  // 打底简约人台轮廓（便于 AI 换装）
  ctx.fillStyle = '#fdfaf5'
  ctx.strokeStyle = '#d3c8b8'
  ctx.lineWidth = 2
  ctx.beginPath()
  ctx.moveTo(w / 2 - preset.shoulder, 194)
  ctx.lineTo(w / 2 + preset.shoulder, 194)
  ctx.quadraticCurveTo(w / 2 + preset.waist, 305, w / 2 + preset.hip, 395)
  ctx.lineTo(w / 2 - preset.hip, 395)
  ctx.quadraticCurveTo(w / 2 - preset.waist, 305, w / 2 - preset.shoulder, 194)
  ctx.closePath()
  ctx.fill()
  ctx.stroke()

  // 手臂与双腿
  ctx.fillStyle = preset.skin
  ctx.fillRect(w / 2 - preset.shoulder - 14, 198, 12, 180)
  ctx.fillRect(w / 2 + preset.shoulder + 2, 198, 12, 180)
  ctx.fillRect(w / 2 - 28, 395, 22, 245)
  ctx.fillRect(w / 2 + 6, 395, 22, 245)

  ctx.fillStyle = '#7d746a'
  ctx.font = '14px sans-serif'
  ctx.textAlign = 'center'
  ctx.fillText(preset.name, w / 2, 692)
  return c.toDataURL('image/jpeg', 0.88)
}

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
  hasCover.value = false
  found.value = []
}

async function pickModel(e) {
  const file = e.target.files?.[0]
  e.target.value = ''
  if (!file) return
  if (!file.type.startsWith('image/')) return toast.err('请选择图片文件')
  modelName.value = file.name
  form.modelSource = 'UPLOAD'
  form.modelImage = await compress(await readFileAsDataUrl(file))
}

function useBuiltinModel(preset) {
  form.modelImage = buildBuiltinModelImage(preset)
  form.modelSource = 'BUILTIN'
  modelName.value = '内置模特：' + preset.name
}

async function findProduct() {
  if (!keyword.value.trim()) return
  try {
    found.value = await api.search(keyword.value.trim())
    if (!found.value.length) toast.err('未找到该货号或品名')
  } catch (e) {
    toast.err(e.message)
  }
}

async function chooseProduct(sku) {
  form.spuNo = sku.spuNo
  found.value = []
  keyword.value = sku.spuNo + ' ' + sku.spuName
  hasCover.value = false
  spuStockRows.value = []
  spuStockColors.value = []
  try {
    const [cover, matrix] = await Promise.all([
      api.getProductCover(sku.spuNo).catch(() => ({ coverImage: '' })),
      api.matrix(props.warehouseId, { keyword: sku.spuNo }).catch(() => ({ colors: [], rows: [] })),
    ])
    if (cover?.coverImage) {
      form.garmentImage = cover.coverImage
      garmentName.value = `款式主图（${sku.spuNo}）`
      hasCover.value = true
    } else {
      form.garmentImage = ''
      garmentName.value = ''
    }
    spuStockColors.value = matrix?.colors || []
    spuStockRows.value = (matrix?.rows || []).filter((r) => r.spuNo === sku.spuNo)
  } catch { /* ignore */ }
}

function clearSpu() {
  form.spuNo = ''
  hasCover.value = false
  spuStockRows.value = []
  spuStockColors.value = []
}

let pollTimer = null
function stopPolling() {
  if (pollTimer) {
    clearTimeout(pollTimer)
    pollTimer = null
  }
  polling.value = false
}

async function pollTask(taskId) {
  polling.value = true
  try {
    const view = await api.tryonTask(taskId)
    result.value = view
    if (view.status === 'QUEUED' || view.status === 'RUNNING') {
      pollTimer = setTimeout(() => pollTask(taskId), 1500)
      return
    }
    stopPolling()
    await Promise.all([loadTasks(), loadStatus()])
    if (view.status === 'SUCCEEDED') toast.ok('试衣效果图已生成')
    else toast.err(view.errorMsg || '试衣生成失败')
  } catch (e) {
    stopPolling()
    toast.err(e.message)
  }
}

async function generate() {
  if (busy.value || polling.value) return
  if (!form.modelImage) return toast.err('请先上传模特/顾客照片或选用内置模特')
  if (!form.garmentImage && !form.spuNo) return toast.err('请选择店内款或上传服装图')
  busy.value = true
  stopPolling()
  try {
    const view = await api.tryonCreate({
      spuNo: form.spuNo || null,
      garmentImage: form.garmentImage || null,
      modelImage: form.modelImage,
      modelSource: form.modelSource,
      prompt: form.prompt || null,
      saveCover: Boolean(form.spuNo && !hasCover.value && form.saveCover && canWriteCatalog.value),
    })
    result.value = view
    toast.info('已进入 RabbitMQ 试衣队列，正在生成…')
    await loadTasks()
    if (view.status === 'QUEUED' || view.status === 'RUNNING') {
      pollTask(view.id)
    }
  } catch (e) {
    toast.err(e.message)
  } finally {
    busy.value = false
  }
}

async function loadStatus() {
  try { status.value = await api.tryonStatus() } catch { /* ignore */ }
}

async function loadTasks() {
  try {
    const page = await api.tryonTasks(1, 12)
    tasks.value = page.records || []
  } catch { /* ignore */ }
}

async function viewTask(task) {
  stopPolling()
  try {
    const view = await api.tryonTask(task.id)
    result.value = view
    if (view.status === 'QUEUED' || view.status === 'RUNNING') {
      pollTask(view.id)
    }
  } catch (e) {
    toast.err(e.message)
  }
}

function download() {
  if (!result.value?.resultImage) return
  const a = document.createElement('a')
  a.href = result.value.resultImage
  a.download = `tryon-${result.value.taskNo || result.value.id || 'result'}.jpg`
  a.click()
}

onMounted(async () => {
  await Promise.all([loadStatus(), loadTasks()])
  const spuNo = String(route.query.spuNo || '').trim()
  if (spuNo) {
    try {
      const hits = await api.search(spuNo)
      const exact = (hits || []).find((k) => k.spuNo === spuNo) || hits?.[0]
      if (exact) await chooseProduct(exact)
    } catch { /* ignore */ }
  }
})
onUnmounted(stopPolling)
</script>

<template>
  <div class="tryon">
    <div v-if="!status.configured" class="card pad warn" role="alert">
      AI 试衣已关闭：请在部署机 .env 填写 AI_TRYON_BASE_URL 与 AI_TRYON_API_KEY 或开启 AI_TRYON_DEMO_FALLBACK=true。
    </div>
    <div v-else class="card pad banner spread">
      <div>
        <strong>{{ status.realAiConfigured ? '真实 AI 试衣已启用' : '演示合成模式（RabbitMQ 异步队列已跑通）' }}</strong>
        <span class="muted"> · 模型：{{ status.model }} · 今日已用 {{ status.usedToday || 0 }}/{{ status.dailyQuota }} 次</span>
      </div>
      <span class="pill" :class="status.realAiConfigured ? 'pill-ok' : 'pill-warn'">
        {{ status.realAiConfigured ? 'REAL AI' : 'DEMO PREVIEW' }}
      </span>
    </div>

    <div class="grid">
      <section class="card pad">
        <h3>1 · 选服装</h3>
        <p class="muted">方式 A：搜店内款（自动带出款式主图与当前仓库余量）</p>
        <div class="row">
          <input v-model.trim="keyword" placeholder="输入货号或品名" style="flex: 1" @keyup.enter="findProduct" />
          <button class="btn" :disabled="!keyword" @click="findProduct">搜索</button>
        </div>
        <ul v-if="found.length" class="hits">
          <li v-for="sku in found.slice(0, 8)" :key="sku.id">
            <button class="btn-ghost" @click="chooseProduct(sku)">
              {{ sku.spuNo }} · {{ sku.spuName }} · {{ sku.color }}/{{ sku.size }}
            </button>
          </li>
        </ul>
        <div v-if="form.spuNo" class="picked-box">
          <div class="spread">
            <span class="picked">已选店内款：{{ form.spuNo }}</span>
            <button class="btn-ghost" @click="clearSpu">清除</button>
          </div>
          <div v-if="spuStockRows.length" class="stock-mini">
            <div v-for="r in spuStockRows" :key="r.size" class="muted">
              <strong>{{ r.size }}</strong>：
              <span v-for="c in spuStockColors" :key="c" style="margin-right: 8px">
                {{ c }} {{ r.cells[c] ?? 0 }}件
              </span>
            </div>
          </div>
        </div>

        <p class="muted" style="margin-top: 10px">
          {{ form.spuNo && !hasCover ? '该款暂无主图，请拍一张或选服装图：' : '方式 B：上传/拍摄服装图' }}
        </p>
        <label class="file">
          <input type="file" accept="image/*" @change="pickGarment" />
          <span>{{ garmentName || '选择服装图片' }}</span>
        </label>
        <label v-if="form.spuNo && !hasCover && form.garmentImage && canWriteCatalog" class="chk">
          <input type="checkbox" v-model="form.saveCover" /> 顺便保存为该款实拍主图（下次免传）
        </label>
        <img v-if="form.garmentImage" :src="form.garmentImage" class="thumb" alt="服装图" />
      </section>

      <section class="card pad">
        <h3>2 · 传模特 / 顾客照</h3>
        <p class="muted">拍顾客正面照，或直接点选下方店用标准模特</p>
        <label class="file">
          <input type="file" accept="image/*" @change="pickModel" />
          <span>{{ modelName || '选择模特/顾客照片' }}</span>
        </label>
        <div class="presets">
          <button v-for="m in BUILTIN_MODELS" :key="m.id" type="button" class="btn" @click="useBuiltinModel(m)">
            {{ m.name }}
          </button>
        </div>
        <img v-if="form.modelImage" :src="form.modelImage" class="thumb" alt="模特图" />

        <label style="margin-top: 10px">穿搭场景提示（可选）
          <input v-model.trim="form.prompt" maxlength="500" placeholder="如：保持店内暖光背景" />
        </label>
        <div class="presets">
          <button v-for="p in SCENE_PRESETS" :key="p" type="button" class="btn-ghost" @click="form.prompt = p">+ {{ p }}</button>
        </div>
        <button class="btn btn-primary" style="margin-top: 10px; width: 100%" :disabled="busy || polling || !status.configured" @click="generate">
          {{ busy ? '提交队列中…' : polling ? '队列异步生成中…' : '加入试衣队列并生成' }}
        </button>
      </section>

      <section class="card pad">
        <h3>3 · 试衣效果</h3>
        <p v-if="!result" class="muted">提交后由 RabbitMQ 后台队列异步生成，支持多人并发排队，完成后可直接发给顾客。</p>
        <template v-else>
          <div class="row" style="margin-bottom: 8px">
            <span class="mono muted">{{ result.taskNo || '#' + result.id }}</span>
            <span class="pill" :class="'st-' + result.status.toLowerCase()">{{ result.status }}</span>
          </div>
          <p v-if="result.status === 'QUEUED' || result.status === 'RUNNING'" class="muted">
            正在排队/渲染中（每 1.5 秒自动刷新进度）…
          </p>
          <div v-if="compareMode && result.resultImage && form.modelImage" class="compare">
            <div>
              <div class="muted" style="font-size: 12px; margin-bottom: 4px">原图</div>
              <img :src="form.modelImage" class="result" alt="顾客原照" />
            </div>
            <div>
              <div class="muted" style="font-size: 12px; margin-bottom: 4px">试衣效果</div>
              <img :src="result.resultImage" class="result" alt="试衣效果图" />
            </div>
          </div>
          <img v-else-if="result.resultImage" :src="result.resultImage" class="result" alt="试衣效果图" />
          <p v-else-if="result.errorMsg" role="alert" class="muted">{{ result.errorMsg }}</p>
          <div v-if="result.resultImage" class="row" style="flex-wrap: wrap">
            <button class="btn btn-primary" @click="download">下载发顾客</button>
            <button v-if="form.modelImage" class="btn" @click="compareMode = !compareMode">
              {{ compareMode ? '单图查看' : '原图对比' }}
            </button>
            <button class="btn" @click="router.push('/sale')">满意去开单</button>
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
          <span class="mono">{{ t.taskNo }}</span>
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
.pad { padding:16px }
.grid { display:grid;grid-template-columns:repeat(auto-fit,minmax(280px,1fr));gap:14px }
.warn { border:1px solid #d97706;background:#fff7ed }
.banner { flex-wrap:wrap;gap:8px }
.hits { list-style:none;padding:0;margin:6px 0;display:grid;gap:4px }
.hits button { width:100%;text-align:left }
.picked-box { margin-top:8px;padding:8px 10px;border-radius:8px;background:#fbf7ef;border:1px solid var(--line);display:grid;gap:4px }
.picked { font-weight:700 }
.stock-mini { font-size:12px;display:grid;gap:2px }
.chk { display:flex;align-items:center;gap:6px;margin-top:6px;font-size:12.5px }
.file { display:block;margin:6px 0 }
.file input { display:block;margin-top:4px }
.presets { display:flex;flex-wrap:wrap;gap:6px;margin-top:6px }
.presets .btn { padding:5px 9px;font-size:12px }
.thumb { max-width:100%;max-height:220px;border-radius:8px;margin-top:8px }
.result { max-width:100%;max-height:520px;border-radius:8px;display:block;margin-bottom:8px }
.compare { display:grid;grid-template-columns:1fr 1fr;gap:8px;margin-bottom:8px }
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
