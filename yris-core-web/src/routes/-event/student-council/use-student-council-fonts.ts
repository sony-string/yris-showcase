import { useEffect } from 'react'

/**
 * 학생회 이벤트 글꼴 — Black Han Sans(제목·버튼·숫자)와 Gothic A1(본문). 둘 다 Google Fonts의 OFL 글꼴을
 * 이 이벤트가 쓰는 글자만 묶은 woff2다(출처 `public/fonts/NOTICE.md`).
 *
 * 사이트 글꼴(`styles.css`의 `@font-face`)에 두지 않고 이 페이지가 열릴 때만 단다 — 다른 화면은 받지 않는다.
 * 이름은 이 페이지 전용(`SC …`)이라 다른 화면 글꼴과 섞이지 않는다. 받는 동안은 시스템 글꼴로 먼저 그린다
 * (`display: swap`). 한 번 단 글꼴은 다시 들어와도 또 달지 않는다.
 *
 * Black Han Sans는 굵기가 하나(400)뿐이라 굵기 범위 전체를 맡긴다 — 쓰는 쪽이 받기 전 시스템 글꼴을 두껍게
 * 그리려고 900을 걸어도 이 글꼴에 가짜 굵게가 얹히지 않는다.
 */
const FACES = [
  {
    family: 'SC Black Han Sans',
    file: 'BlackHanSans-Regular',
    weight: '1 1000',
  },
  { family: 'SC Gothic A1', file: 'GothicA1-Black', weight: '900' },
  { family: 'SC Gothic A1', file: 'GothicA1-Bold', weight: '700' },
  { family: 'SC Gothic A1', file: 'GothicA1-Medium', weight: '500' },
] as const

let isRegistered = false

function registerStudentCouncilFonts() {
  // jsdom처럼 글꼴 API가 없는 환경에서는 건너뛴다 — 시스템 글꼴로 그대로 읽힌다.
  if (isRegistered || typeof FontFace === 'undefined') return
  isRegistered = true
  for (const { family, file, weight } of FACES) {
    const face = new FontFace(
      family,
      `url(/fonts/event/${file}.subset.woff2) format('woff2')`,
      { weight, display: 'swap' },
    )
    document.fonts.add(face)
    // 못 받으면 시스템 글꼴로 남는다 — 화면을 막을 일이 아니다.
    face.load().catch(() => undefined)
  }
}

export function useStudentCouncilFonts() {
  useEffect(registerStudentCouncilFonts, [])
}
