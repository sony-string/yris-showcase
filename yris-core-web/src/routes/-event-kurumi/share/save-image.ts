/** 이 기기가 파일을 공유 시트에 실을 수 있나 — 휴대폰 크롬·사파리는 되고, 대부분의 PC 브라우저는 안 된다. */
export function canShareFiles(data: ShareData): boolean {
  return (
    typeof navigator.share === 'function' &&
    typeof navigator.canShare === 'function' &&
    navigator.canShare(data)
  )
}

/** 내려받기가 시작된 뒤 주소를 걷는 시간 — 바로 걷으면 일부 브라우저가 빈 파일을 받는다. */
const REVOKE_DELAY_MS = 60_000

/** PNG 내려받기 — 보이지 않는 `<a download>`를 눌러 파일 이름 그대로 저장하게 한다. */
export function downloadBlob(blob: Blob, fileName: string): void {
  const href = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = href
  anchor.download = fileName
  anchor.rel = 'noopener'
  document.body.append(anchor)
  anchor.click()
  anchor.remove()
  window.setTimeout(() => URL.revokeObjectURL(href), REVOKE_DELAY_MS)
}
