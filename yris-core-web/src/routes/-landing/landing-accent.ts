/**
 * 랜딩(/landing) accent — 가이드 챕터는 보라, 같이보기 챕터는 코랄만 쓴다. 그 밖(제목·배지·체크·번호·선·CTA)은
 * 전부 중립이다.
 *
 * - `watched`(보라): 본 구간·내 진행 — 회차 띠의 채움과 손잡이, 「N화까지」 칩. 밝은 면(가이드) 위에 쓴다.
 * - 코랄(방장·실시간)은 같이보기 챕터의 어두운 화면 면 위에서만 쓰므로 그 면의 토큰 `landing-screen-coral`을
 *   직접 쓴다(여기 두지 않는다).
 *
 * 한 화면(뷰포트 하나)에 눈에 띄는 accent는 두 번까지다(`temp/landing/STYLE.md`).
 *
 * 작은 글씨 `text`는 라이트·다크 모두 바탕 대비 4.5:1을 넘는 색만 쓴다 — 로고 보라(`brand-violet`)는
 * 흰 바탕에서 3.8:1이라 글씨는 `brand-violet-ink`다. 채움 위 글씨는 `text-on-accent`다.
 *
 * 쓰는 조각만 둔다. Tailwind가 클래스를 찾을 수 있게 문자열을 통째로 적는다(조립 금지).
 */
export const LANDING_ACCENT = {
  watched: {
    /** 작은 글씨·아이콘 색. */
    text: 'text-brand-violet-ink',
    /** 채움 — 띠 채움·손잡이·표식. 위 글씨는 `text-on-accent`. */
    solid: 'bg-brand-violet-ink',
    /** 옅은 바탕 — 칩. 위 글씨는 `text`. */
    soft: 'bg-brand-violet/10',
    /** 키보드 초점 링 색. */
    ring: 'focus-visible:outline-brand-violet-ink',
  },
} as const

// 모양만 — 초점 링 색은 바탕마다 다르므로 종류(`BUTTON_COLOR`)가 붙인다.
const BUTTON_BASE =
  'inline-flex h-12 shrink-0 items-center justify-center gap-2 rounded-full px-6 text-base font-bold whitespace-nowrap lg:text-landing-label transition duration-(--duration-fast) ease-out focus-visible:outline-2 focus-visible:outline-offset-2 active:translate-y-px motion-reduce:transition-none'

/**
 * 랜딩 CTA의 공통 모양 — 서비스 버튼과 같은 알약(높이 48), 초점 링, 누르면 1px 눌림. 색은 붙이지 않는다.
 * 초점 링은 밝은 면 기준(잉크)이다. 어두운 화면 면 위에서는 `landingButtonClass('screen')`을 쓴다.
 */
export const LANDING_BUTTON_SHAPE = `${BUTTON_BASE} focus-visible:outline-accent`

/**
 * CTA 종류 — 밝은 면: `primary`(서비스 잉크로 채운 주요 버튼) · `secondary`(테두리 보조 버튼).
 * 어두운 화면 면(같이보기 챕터·표지의 같이보기 문): `screen`(흰 알약) · `screenSecondary`(옅은 테두리).
 */
export type LandingButtonVariant =
  'primary' | 'secondary' | 'screen' | 'screenSecondary'

const BUTTON_COLOR: Record<LandingButtonVariant, string> = {
  primary:
    'bg-accent text-on-accent hover:opacity-90 focus-visible:outline-accent',
  secondary:
    'border border-border-strong text-primary hover:bg-muted focus-visible:outline-accent',
  screen:
    'bg-on-landing-screen text-landing-screen hover:opacity-90 focus-visible:outline-on-landing-screen',
  screenSecondary:
    'border border-on-landing-screen-muted text-on-landing-screen hover:bg-landing-screen-raised focus-visible:outline-on-landing-screen',
}

/**
 * 랜딩 CTA 버튼 클래스 — `<Link className={landingButtonClass()}>`처럼 링크에 붙인다.
 *
 * CTA는 축 색을 쓰지 않는다(가이드든 같이보기든 같은 잉크). 한 면에 채운 알약(`primary`·`screen`)은 하나만 둔다.
 */
export function landingButtonClass(
  variant: LandingButtonVariant = 'primary',
): string {
  return `${BUTTON_BASE} ${BUTTON_COLOR[variant]}`
}
