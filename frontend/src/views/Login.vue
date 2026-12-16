<script setup>
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api, session, BizError } from '../api'
import { isWeChatBrowser } from '../scanner'
import { toast } from '../toast'

const router = useRouter()
const phone = ref('')
const password = ref('')
const loading = ref(false)
const wxEnabled = ref(false)
const wxAppId = ref('')
const bindTicket = ref('')
const inWeChat = isWeChatBrowser()

async function submit() {
  if (loading.value) return
  loading.value = true
  try {
    const data = bindTicket.value
      ? await api.wechatBind({ bindTicket: bindTicket.value, phone: phone.value.trim(), password: password.value })
      : await api.login(phone.value.trim(), password.value)
    session.save(data.token, data.user)
    sessionStorage.removeItem('yl.manualLogout')
    toast.ok(bindTicket.value ? '微信绑定成功，下次进公众号免密登录' : `欢迎回来，${data.user.nickname || data.user.phone}`)
    // 清掉 URL 上的一次性微信 code 参数
    if (location.search.includes('code=')) {
      history.replaceState(null, '', location.pathname + '#/home')
    }
    router.push('/home')
  } catch (e) {
    // 后端故意不区分"手机号不存在"和"密码错"，前端也不能自作聪明地提示是哪一种
    toast.err(e instanceof BizError ? e.message : '网络异常，请检查是否连上店里 WiFi')
  } finally {
    loading.value = false
  }
}

function startWeChatOAuth() {
  if (!wxAppId.value) return
  const redirect = encodeURIComponent(location.origin + location.pathname + '#/login')
  location.href = `https://open.weixin.qq.com/connect/oauth2/authorize?appid=${encodeURIComponent(wxAppId.value)}&redirect_uri=${redirect}&response_type=code&scope=snsapi_base&state=yilian#wechat_redirect`
}

onMounted(async () => {
  try {
    const cfg = await api.wechatConfig()
    wxEnabled.value = Boolean(cfg?.enabled)
    wxAppId.value = cfg?.appId || ''
  } catch { /* ignore */ }

  const params = new URLSearchParams(location.search)
  const code = params.get('code')
  if (code && wxEnabled.value) {
    loading.value = true
    try {
      const res = await api.wechatLogin(code)
      if (res.bound && res.session) {
        session.save(res.session.token, res.session.user)
        sessionStorage.removeItem('yl.manualLogout')
        history.replaceState(null, '', location.pathname + '#/home')
        toast.ok(`微信免密登录成功，${res.session.user.nickname}`)
        router.push('/home')
        return
      }
      if (res.bindTicket) {
        bindTicket.value = res.bindTicket
        toast.info('首次从公众号进入，请用手机号和密码绑定一次')
      }
    } catch (e) {
      toast.err(e.message || '微信登录失败，请改用手机号密码登录')
    } finally {
      loading.value = false
    }
  } else if (inWeChat && wxEnabled.value && sessionStorage.getItem('yl.manualLogout') !== '1') {
    // 从公众号菜单首次打开 H5 时自动走 snsapi_base 静默授权
    startWeChatOAuth()
  }
})
</script>

<template>
  <div class="wrap">
    <div class="panel card">
      <div class="mark">衣</div>
      <h2>衣恋时尚女装 · 扫码出入库</h2>
      <p class="muted sub">
        {{ bindTicket ? '首次微信授权，验证手机号与密码后绑定免密登录' : '微信公众号 H5 · 免上架手机 App · 柜台扫码同步' }}
      </p>

      <form @submit.prevent="submit">
        <label>手机号</label>
        <input v-model="phone" autocomplete="username" placeholder="登录手机号" inputmode="tel" required />
        <label style="margin-top: 12px">密码</label>
        <input v-model="password" type="password" autocomplete="current-password" placeholder="密码" required />

        <button class="btn btn-primary" style="width: 100%; margin-top: 18px" :disabled="loading">
          {{ loading ? '处理中…' : (bindTicket ? '验证并绑定微信' : '登录') }}
        </button>
      </form>

      <button v-if="wxEnabled && !bindTicket && inWeChat" type="button" class="btn wx-btn"
              :disabled="loading" @click="startWeChatOAuth">
        微信一键登录
      </button>
    </div>
    <div class="side-note">
      <h3>今天店里怎么样？</h3>
      <p>扫码出入库实时同步，断网保存的单据联网自动补传。支持公众号菜单直达或手机浏览器「添加到主屏幕」。</p>
    </div>
  </div>
</template>

<style scoped>
.wrap {
  height: 100%;
  display: grid;
  grid-template-columns: 420px 1fr;
  align-items: center;
  gap: 60px;
  padding: 0 8vw;
  background: radial-gradient(1200px 600px at 80% 10%, #fbf7ef 0%, var(--paper) 60%);
}
.panel { padding: 32px 30px; }
.mark {
  width: 42px; height: 42px; border-radius: 10px; background: var(--accent);
  color: #fff; display: grid; place-items: center; font-family: "Songti SC", serif;
  font-size: 22px; margin-bottom: 16px;
}
h2 { font-size: 21px; }
.sub { margin: 8px 0 22px; font-size: 13px; }
label { display: block; font-size: 12.5px; color: var(--muted); margin-bottom: 6px; }
input { width: 100%; }
.wx-btn {
  width: 100%; margin-top: 10px; background: #07c160; border-color: #07c160; color: #fff; font-weight: 600;
}
.side-note h3 { font-size: 30px; line-height: 1.35; max-width: 420px; }
.side-note p { color: var(--muted); max-width: 380px; line-height: 1.9; }
@media (max-width: 900px) {
  .wrap { grid-template-columns: 1fr; padding: 16px; }
  .side-note { display: none; }
}
</style>
