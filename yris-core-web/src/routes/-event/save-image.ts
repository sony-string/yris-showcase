/** 내려받기가 시작된 뒤 파일 주소를 걷는 시간 — 바로 걷으면 일부 브라우저가 빈 파일을 받는다. */
const REVOKE_DELAY_MS = 60_000

/**
 * 메신저·SNS 앱 안의 브라우저 — 이 안에서는 `<a download>`가 막히거나 아무 일도 일어나지 않는다. 카카오톡·인스타그램·
 * 페이스북·네이버·라인·다음 앱의 사용자 에이전트 표시로 가른다.
 */
const IN_APP_BROWSER =
  /KAKAOTALK|Instagram|FBAN|FBAV|NAVER\(inapp|Line\/|DaumApps/i

export function isInAppBrowser(userAgent: string): boolean {
  return IN_APP_BROWSER.test(userAgent)
}

/** 보이지 않는 `<a download>`를 눌러 파일 이름 그대로 내려받게 한다. */
export function downloadFile(file: File): void {
  const href = URL.createObjectURL(file)
  const anchor = document.createElement('a')
  anchor.href = href
  anchor.download = file.name
  anchor.rel = 'noopener'
  document.body.append(anchor)
  anchor.click()
  anchor.remove()
  window.setTimeout(() => URL.revokeObjectURL(href), REVOKE_DELAY_MS)
}
