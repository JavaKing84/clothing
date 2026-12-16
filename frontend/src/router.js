import { createRouter, createWebHashHistory } from 'vue-router'
import { session } from './api'

import Login from './views/Login.vue'
import Home from './views/Home.vue'
import Sale from './views/Sale.vue'
import Stock from './views/Stock.vue'
import Inbound from './views/Inbound.vue'
import Report from './views/Report.vue'
import Ledger from './views/Ledger.vue'
import Catalog from './views/Catalog.vue'
import TryOn from './views/TryOn.vue'
import Stocktake from './views/Stocktake.vue'
import Returns from './views/Returns.vue'
import Transfer from './views/Transfer.vue'
import Users from './views/Users.vue'
import PrintDoc from './views/PrintDoc.vue'

const routes = [
  { path: '/login', component: Login, meta: { public: true, title: '登录' } },
  { path: '/', redirect: '/home' },
  { path: '/home', component: Home, meta: { title: '首页看板' } },
  { path: '/sale', component: Sale, meta: { title: '扫码开单' } },
  { path: '/inbound', component: Inbound, meta: { title: '扫码入库' } },
  { path: '/stock', component: Stock, meta: { title: '库存矩阵' } },
  { path: '/tryon', component: TryOn, meta: { title: 'AI 试衣', permission: 'tryon:use' } },
  { path: '/stocktake', component: Stocktake, meta: { title: '盘点挂账' } },
  { path: '/returns', component: Returns, meta: { title: '退换货' } },
  { path: '/transfer', component: Transfer, meta: { title: '门店调拨' } },
  { path: '/report', component: Report, meta: { title: '经营报表' } },
  { path: '/ledger', component: Ledger, meta: { title: '出入库流水' } },
  { path: '/catalog', component: Catalog, meta: { title: '商品建档', permission: 'catalog:write' } },
  { path: '/users', component: Users, meta: { title: '员工管理', permission: 'user:manage' } },
  { path: '/print/:type/:no', component: PrintDoc, meta: { title: '单据打印', bare: true } },
]

const router = createRouter({ history: createWebHashHistory(), routes })

router.beforeEach((to) => {
  document.title = (to.meta.title ? to.meta.title + ' · ' : '') + '衣恋时尚女装'
  if (!to.meta.public && !session.token) return '/login'
  if (to.meta.permission && !session.can(to.meta.permission)) return '/home'
  if (to.path === '/login' && session.token) return '/home'
  return true
})

export default router
