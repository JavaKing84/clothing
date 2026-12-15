import { Capacitor } from '@capacitor/core'

export const scanner = {
  available: () => Capacitor.isNativePlatform(),
  async scan() {
    const { CapacitorBarcodeScanner, CapacitorBarcodeScannerTypeHint } = await import('@capacitor/barcode-scanner')
    const result = await CapacitorBarcodeScanner.scanBarcode({
      hint: CapacitorBarcodeScannerTypeHint.ALL,
      scanInstructions: '将吊牌上的条码放入取景框',
      android: { scanningLibrary: 'zxing' },
    })
    return result.ScanResult?.trim() || ''
  },
}
