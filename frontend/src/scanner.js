import { Capacitor } from '@capacitor/core'
import { api } from './api'

/**
 * 三层自适应扫码引擎（安卓 / 苹果 / 微信 / 原生 App 全覆盖）：
 * 1) Capacitor 原生壳 → @capacitor/barcode-scanner
 * 2) 微信公众号内（MicroMessenger）→ JS-SDK wx.scanQRCode
 * 3) 普通手机浏览器（HTTPS 或 localhost）→ WebRTC getUserMedia + BarcodeDetector 取景弹窗
 */
export function isWeChatBrowser() {
  return /MicroMessenger/i.test(navigator.userAgent || '')
}

let wxScriptPromise = null
let wxConfiguredUrl = ''
function loadWeChatSdk() {
  if (window.wx) return Promise.resolve(window.wx)
  if (!wxScriptPromise) {
    wxScriptPromise = new Promise((resolve, reject) => {
      const script = document.createElement('script')
      script.src = 'https://res.wx.qq.com/open/js/jweixin-1.6.0.js'
      script.onload = () => (window.wx ? resolve(window.wx) : reject(new Error('微信 JS-SDK 初始化失败')))
      script.onerror = () => reject(new Error('无法加载微信扫码组件'))
      document.head.appendChild(script)
    })
  }
  return wxScriptPromise
}

async function scanViaWeChat() {
  const wx = await loadWeChatSdk()
  const currentUrl = location.href.split('#')[0]
  if (wxConfiguredUrl !== currentUrl) {
    const sig = await api.wechatJsSdk(currentUrl)
    await new Promise((resolve, reject) => {
      wx.config({
        debug: false,
        appId: sig.appId,
        timestamp: sig.timestamp,
        nonceStr: sig.nonceStr,
        signature: sig.signature,
        jsApiList: ['scanQRCode'],
      })
      wx.ready(() => { wxConfiguredUrl = currentUrl; resolve() })
      wx.error((err) => { wxConfiguredUrl = ''; reject(new Error(err?.errMsg || '微信扫码授权失败')) })
    })
  }
  return new Promise((resolve, reject) => {
    wx.scanQRCode({
      needResult: 1,
      scanType: ['barCode', 'qrCode'],
      success: (res) => {
        const raw = (res?.resultStr || '').trim()
        // 微信条形码常返回 "CODE_128,6901234567890"
        const code = raw.includes(',') ? raw.split(',').pop().trim() : raw
        resolve(code)
      },
      cancel: () => resolve(''),
      fail: (err) => reject(new Error(err?.errMsg || '微信扫一扫调用失败')),
    })
  })
}

async function scanViaWebCamera() {
  if (!navigator.mediaDevices?.getUserMedia) {
    throw new Error('当前浏览器不支持摄像头，请使用扫码枪、微信打开或手动输入货号')
  }
  if (!('BarcodeDetector' in window)) {
    throw new Error('当前浏览器未内置条码识别（iOS Safari 请通过微信公众号打开，或使用扫码枪/手输货号）')
  }
  const detector = new window.BarcodeDetector({
    formats: ['code_128', 'ean_13', 'ean_8', 'code_39', 'qr_code'],
  })

  return new Promise((resolve, reject) => {
    const overlay = document.createElement('div')
    overlay.style.cssText = 'position:fixed;inset:0;z-index:99;background:rgba(15,14,12,.92);display:grid;place-items:center;padding:16px'
    overlay.innerHTML = `
      <div style="width:min(100%,420px);background:#1c1a17;color:#fbf7ef;border-radius:14px;padding:14px;display:grid;gap:10px">
        <div style="display:flex;justify-content:space-between;align-items:center">
          <strong style="font-size:15px">将吊牌条码对准取景框</strong>
          <button type="button" id="yl-cam-close" style="background:#3d3831;color:#fff;border:0;padding:6px 12px;border-radius:8px;cursor:pointer">关闭</button>
        </div>
        <div style="position:relative;border-radius:10px;overflow:hidden;background:#000;aspect-ratio:4/3">
          <video playsinline muted autoplay style="width:100%;height:100%;object-fit:cover"></video>
          <div style="position:absolute;inset:20% 10%;border:2px solid #e67e22;border-radius:8px;pointer-events:none"></div>
        </div>
        <div style="font-size:12px;color:#c8bfb2;text-align:center">提示：光暗时可移近吊牌，识别后自动填入</div>
      </div>`
    document.body.appendChild(overlay)

    const video = overlay.querySelector('video')
    const closeBtn = overlay.querySelector('#yl-cam-close')
    let stream = null
    let stopped = false
    let rafId = 0

    const cleanup = () => {
      stopped = true
      if (rafId) cancelAnimationFrame(rafId)
      stream?.getTracks().forEach((t) => t.stop())
      overlay.remove()
    }
    closeBtn.onclick = () => { cleanup(); resolve('') }

    navigator.mediaDevices.getUserMedia({ video: { facingMode: { ideal: 'environment' } }, audio: false })
      .then((s) => {
        if (stopped) { s.getTracks().forEach((t) => t.stop()); return }
        stream = s
        video.srcObject = s
        video.play().catch(() => {})
        const tick = async () => {
          if (stopped) return
          if (video.readyState >= 2) {
            try {
              const hits = await detector.detect(video)
              const raw = hits?.[0]?.rawValue?.trim()
              if (raw) { cleanup(); resolve(raw); return }
            } catch { /* ignore frame error */ }
          }
          rafId = requestAnimationFrame(tick)
        }
        rafId = requestAnimationFrame(tick)
      })
      .catch((err) => {
        cleanup()
        reject(new Error('无法打开相机（需 HTTPS 或授予相机权限）：' + (err?.message || '')))
      })
  })
}

export const scanner = {
  available: () => Capacitor.isNativePlatform() || isWeChatBrowser() || Boolean(navigator.mediaDevices?.getUserMedia),
  async scan() {
    if (Capacitor.isNativePlatform()) {
      const { CapacitorBarcodeScanner, CapacitorBarcodeScannerTypeHint } = await import('@capacitor/barcode-scanner')
      const result = await CapacitorBarcodeScanner.scanBarcode({
        hint: CapacitorBarcodeScannerTypeHint.ALL,
        scanInstructions: '将吊牌上的条码放入取景框',
        android: { scanningLibrary: 'zxing' },
      })
      return result.ScanResult?.trim() || ''
    }
    if (isWeChatBrowser()) {
      try {
        const cfg = await api.wechatConfig()
        if (cfg?.enabled) {
          return await scanViaWeChat()
        }
      } catch {
        // 公众号未配置时降级到浏览器 WebRTC 摄像头
      }
    }
    return scanViaWebCamera()
  },
}
