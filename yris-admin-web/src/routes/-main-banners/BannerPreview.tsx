/**
 * 사용자 웹 메인 맨 위 캐러셀의 축소판 (SPEC-FDH-391 §5 미리보기 · §6 캐러셀 조형).
 *
 * PC는 겹쳐 쌓기 — 앞 장은 칸 폭의 85%·5:2, 뒤 두 장은 오른쪽으로 비켜 작고 어둡게 깔린다(core-web과 같은 비율:
 * 칸 폭의 7.5%·15%만큼 비키고 .92·.84로 줄고 .55·.35로 어두워진다). 모바일은 휴대폰 틀 안 4:3 한 장이다.
 */

export interface SlideContent {
  key: string | number
  /** 없으면 어두운 자리 — 편집 화면의 «다른 배너 자리»나 깨진 사진이다. */
  imageUrl: string | null
  eyebrow?: string | null
  title?: string | null
  description?: string | null
  ctaLabel?: string | null
}

type Device = 'pc' | 'mobile'

const TEXT = {
  pc: {
    box: 'left-5 right-5 bottom-[18px] gap-[5px]',
    title: 'text-[18px]',
    description: 'text-[10px]',
    cta: 'h-[22px] px-2.5 text-[10px]',
  },
  mobile: {
    box: 'left-4 right-4 bottom-4 gap-[5px]',
    title: 'text-[19px]',
    description: 'text-[12px]',
    cta: 'h-[30px] px-3 text-[12px]',
  },
} as const

function Slide({ slide, device }: { slide: SlideContent; device: Device }) {
  const text = TEXT[device]
  const hasText = Boolean(
    slide.eyebrow || slide.title || slide.description || slide.ctaLabel,
  )
  return (
    <>
      {slide.imageUrl && (
        <img
          src={slide.imageUrl}
          alt=""
          // 사진 주소가 깨지면 어두운 바탕 위에 문구만 남긴다(§9).
          onError={(event) => {
            event.currentTarget.style.visibility = 'hidden'
          }}
          className="absolute inset-0 size-full object-cover"
        />
      )}
      {hasText && (
        <>
          <span
            aria-hidden
            className="absolute inset-0 bg-linear-to-b from-black/5 via-black/35 via-45% to-black/80"
          />
          <div
            className={`text-on-dark absolute flex flex-col items-start ${text.box}`}
          >
            {slide.eyebrow && (
              <span className="text-[10px] opacity-90">{slide.eyebrow}</span>
            )}
            {slide.title && (
              <span className={`font-bold ${text.title}`}>{slide.title}</span>
            )}
            {slide.description && (
              <span className={`opacity-90 ${text.description}`}>
                {slide.description}
              </span>
            )}
            {slide.ctaLabel && (
              <span
                className={`bg-surface text-primary mt-1 inline-flex items-center rounded-full font-bold ${text.cta}`}
              >
                {slide.ctaLabel} →
              </span>
            )}
          </div>
        </>
      )}
    </>
  )
}

const CARD =
  'bg-inverted absolute top-0 left-0 aspect-[5/2] w-[85%] overflow-hidden rounded-lg'

/** 겹쳐 쌓기 — `slides[0]`이 앞 장이다. 넷째부터는 그리지 않는다. */
export function PcStack({
  slides,
  className = '',
}: {
  slides: SlideContent[]
  className?: string
}) {
  const [front, back1, back2] = slides
  return (
    <div className={`relative aspect-[1/0.34] ${className}`}>
      {back2 && (
        <div
          aria-hidden
          className={`${CARD} origin-right translate-x-[17.65%] scale-[.84] brightness-[.35]`}
        >
          <Slide slide={back2} device="pc" />
        </div>
      )}
      {back1 && (
        <div
          aria-hidden
          className={`${CARD} origin-right translate-x-[8.82%] scale-[.92] brightness-[.55]`}
        >
          <Slide slide={back1} device="pc" />
        </div>
      )}
      {front && (
        <div className={CARD} data-testid="preview-front">
          <Slide slide={front} device="pc" />
        </div>
      )}
    </div>
  )
}

export function Dots({ total, index }: { total: number; index: number }) {
  if (total < 2) return null
  return (
    <div aria-hidden className="flex items-center justify-center gap-1.5">
      {Array.from({ length: total }, (_, i) => (
        <span
          key={i}
          className={
            i === index
              ? 'bg-primary h-2 w-5 rounded-full'
              : 'bg-border-strong size-2 rounded-full'
          }
        />
      ))}
    </div>
  )
}

/** 휴대폰 틀 — 위에 검색 줄 자리, 가운데 4:3 한 장, 아래 점 표시. */
export function PhoneFrame({
  slide,
  total,
  index,
}: {
  slide: SlideContent | undefined
  total: number
  index: number
}) {
  return (
    <div className="border-border-strong bg-surface flex w-[330px] flex-col gap-3 rounded-[28px] border pt-[18px] pb-6">
      <div className="bg-muted mx-4 h-[22px] rounded-md" />
      {slide ? (
        <div
          className="bg-inverted relative mx-4 aspect-[4/3] overflow-hidden rounded-xl"
          data-testid="preview-front"
        >
          <Slide slide={slide} device="mobile" />
        </div>
      ) : (
        <div className="bg-muted mx-4 aspect-[4/3] rounded-xl" />
      )}
      <Dots total={total} index={index} />
    </div>
  )
}
