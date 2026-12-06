/**
 * 공유 링크의 오리진 — 짧은 주소 `yris.moe`다. 지금 열린 오리진(`window.location.origin`)을 쓰지 않는다:
 * 어느 배포에서 복사해도 같은 주소가 나가야 한다. `yris.moe`는 경로·쿼리를 그대로 둔 채 `yris.live`로
 * 301 이동한다.
 */
export const SHARE_ORIGIN = 'https://yris.moe'

/**
 * 앱 경로(`/`로 시작, 쿼리 포함 가능)를 공유 링크로 바꾼다 — 화면 밖으로 내보내는 링크(복사·공유 시트)는
 * 전부 이 함수를 거친다. 표시 언어(`?lang=`)는 붙이지 않는다 — 받는 사람의 언어로 열린다.
 */
export function shareUrl(path: string): string {
  return `${SHARE_ORIGIN}${path}`
}

/**
 * 카카오톡 메시지에 싣는 공유 링크 — 유입을 `utm_source=kakao`로 가른다(시청 유형 이벤트와 같은 꼬리표). 복사·기기
 * 공유·X 링크에는 꼬리표를 달지 않는다.
 */
export function kakaoShareUrl(path: string): string {
  const separator = path.includes('?') ? '&' : '?'
  return shareUrl(`${path}${separator}utm_source=kakao`)
}

/** X 글쓰기 창 주소 — 공식 웹 인텐트(`x.com/intent/tweet`)에 문구와 주소를 싣는다. 새 창으로 연다. */
export function xShareUrl(text: string, url: string): string {
  return `https://x.com/intent/tweet?${new URLSearchParams({ text, url }).toString()}`
}
