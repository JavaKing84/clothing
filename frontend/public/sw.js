// 轻量 PWA Service Worker：仅缓存构建后的静态资源，/api 一律直连网络（离线单据由 IndexedDB order-queue.js 托管）。
const CACHE_NAME = 'yilian-shell-v1'

self.addEventListener('install', (event) => {
  self.skipWaiting()
  event.waitUntil(
    caches.open(CACHE_NAME).then((cache) => cache.addAll(['./', './index.html', './manifest.webmanifest', './icon.svg'])).catch(() => {}),
  )
})

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys().then((keys) => Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k)))),
  )
  self.clients.claim()
})

self.addEventListener('fetch', (event) => {
  const req = event.request
  if (req.method !== 'GET') return
  const url = new URL(req.url)
  if (url.origin !== self.location.origin || url.pathname.startsWith('/api/') || url.pathname.startsWith('/actuator/')) {
    return
  }
  event.respondWith(
    fetch(req)
      .then((resp) => {
        if (resp.ok && (url.pathname.startsWith('/assets/') || url.pathname === '/' || url.pathname === '/index.html')) {
          const clone = resp.clone()
          caches.open(CACHE_NAME).then((cache) => cache.put(req, clone)).catch(() => {})
        }
        return resp
      })
      .catch(() => caches.match(req).then((hit) => hit || caches.match('./index.html'))),
  )
})
