const KEY =
  'border-border-strong text-primary inline-grid h-6 min-w-6 place-items-center rounded-sm border px-1 font-sans text-base leading-none font-bold'

/**
 * 회차 띠 키 힌트 「← →」 — 마우스·트랙패드가 있는 화면에서만 보인다(터치 화면은 끌거나 누른다). 키 모양만
 * 남기고 설명 글자는 두지 않는다(띠를 직접 옮길 수 있다는 건 손잡이와 슬라이더가 보여 준다).
 *
 * 슬라이더 이름과 값이 이미 조작을 알려서 보조 기술에서는 숨긴다.
 */
export function EpisodeStripHint() {
  return (
    <p aria-hidden className="hidden items-center gap-1.5 pointer-fine:flex">
      <kbd className={KEY}>←</kbd>
      <kbd className={KEY}>→</kbd>
    </p>
  )
}
