<script setup>
import { onMounted, reactive, ref } from 'vue'
import { api, session } from '../api'
import { toast } from '../toast'

const list = ref([])
const busy = ref(false)
const form = reactive({ phone: '', nickname: '', password: '', role: 'CLERK' })

async function load() {
  try {
    list.value = await api.users()
  } catch (e) {
    toast.err(e.message || '加载员工列表失败')
  }
}

onMounted(load)

async function create() {
  if (busy.value) return
  busy.value = true
  try {
    await api.createUser({ ...form })
    toast.ok('员工账号已添加')
    form.phone = ''
    form.nickname = ''
    form.password = ''
    await load()
  } catch (e) {
    toast.err(e.message)
  } finally {
    busy.value = false
  }
}

async function toggle(u) {
  const next = u.status !== 1
  if (!window.confirm(`确定要${next ? '启用' : '停用'} ${u.nickname}（${u.phone}）吗？`)) return
  try {
    await api.setUserStatus(u.id, next)
    toast.ok(next ? '已启用' : '已停用，对方登录将立即失效')
    await load()
  } catch (e) {
    toast.err(e.message)
  }
}

async function resetPwd(u) {
  const pwd = window.prompt(`为 ${u.nickname} 设置新密码（至少 8 位）：`)
  if (!pwd) return
  try {
    await api.resetUserPassword(u.id, pwd)
    toast.ok('密码已重置')
  } catch (e) {
    toast.err(e.message)
  }
}

async function unbindSelf() {
  if (!window.confirm('确定解绑当前账号的微信公众号授权吗？')) return
  try {
    await api.wechatUnbind()
    toast.ok('已解绑微信，下次从公众号进入需重新验证绑定')
  } catch (e) {
    toast.err(e.message)
  }
}
</script>

<template>
  <div class="users-wrap">
    <form class="card pad" @submit.prevent="create">
      <h3>新增门店账号（店主 2 人 / 店员 2–3 人）</h3>
      <p class="muted">店员可扫码出入库、盘点、使用 AI 试衣及查看个人业绩；进价与利润仅店主可见。</p>
      <div class="grid">
        <label>手机号（11 位）<input v-model.trim="form.phone" maxlength="11" inputmode="tel" required /></label>
        <label>姓名<input v-model.trim="form.nickname" maxlength="32" required /></label>
        <label>初始密码（至少 8 位）<input v-model="form.password" type="password" minlength="8" required /></label>
        <label>角色
          <select v-model="form.role">
            <option value="CLERK">店员</option>
            <option value="OWNER">店主</option>
          </select>
        </label>
      </div>
      <div class="row" style="margin-top: 10px">
        <button class="btn btn-primary" :disabled="busy">添加账号</button>
        <button type="button" class="btn" @click="unbindSelf">解绑我的微信</button>
      </div>
    </form>

    <section class="card pad">
      <h3>团队账号列表</h3>
      <div class="table-wrap" style="margin-top: 10px">
        <table>
          <thead>
            <tr><th>姓名</th><th>手机号</th><th>角色</th><th>状态</th><th>操作</th></tr>
          </thead>
          <tbody>
            <tr v-for="u in list" :key="u.id">
              <td><strong>{{ u.nickname }}</strong></td>
              <td class="mono">{{ u.phone }}</td>
              <td><span class="pill" :class="{ 'pill-accent': u.role === 'OWNER' }">{{ u.roleLabel }}</span></td>
              <td>
                <span class="pill" :class="u.status === 1 ? 'pill-ok' : 'pill-warn'">
                  {{ u.status === 1 ? '在职' : '已停用' }}
                </span>
              </td>
              <td class="row">
                <button class="btn" @click="resetPwd(u)">重置密码</button>
                <button v-if="u.id !== session.user?.id" class="btn-ghost" @click="toggle(u)">
                  {{ u.status === 1 ? '停用' : '启用' }}
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </div>
</template>

<style scoped>
.users-wrap { display: grid; gap: 14px; max-width: 900px }
.pad { padding: 16px }
.grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 10px; margin-top: 10px }
label { display: grid; gap: 4px }
.table-wrap { overflow-x: auto }
</style>
