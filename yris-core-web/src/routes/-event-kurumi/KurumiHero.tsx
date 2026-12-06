import { useTranslation } from 'react-i18next'
import { CoverShare } from './CoverShare'
import { CandleCluster, KurumiStamp } from './KurumiDecor'
import { useKurumiName } from './kurumi-name'
import { BODY_FONT, CARD, DISPLAY_FONT } from './kurumi-theme'
import type { NotifyKurumi } from './use-kurumi-snackbar'

interface KurumiHeroProps {
  onNotify: NotifyKurumi
}

/**
 * 표지 — 줄무늬색 바탕에 Eyebrow·제목·한 줄 소개·페이지 공유, 그리고 캐릭터 자리(공식 그림과 캔들 장식).
 * 데스크톱은 글 왼쪽 · 캐릭터 자리 오른쪽, 휴대폰은 글 아래에 캐릭터 자리가 온다. 스탬프는 데스크톱에
 * BUY!·SELL! 둘, 휴대폰에 BUY! 하나다.
 */
export function KurumiHero({ onNotify }: KurumiHeroProps) {
  const { t } = useTranslation()
  const name = useKurumiName()
  const title = t('event.kurumi.hero.title', { name })
  const lead = t('event.kurumi.hero.lead', { name })

  return (
    <div className="bg-(--ku-stripe) px-4 py-6 md:pt-12 md:pb-14">
      <div className="relative mx-auto grid w-full max-w-260 gap-5 lg:grid-cols-[520fr_472fr] lg:items-center lg:gap-12">
        <KurumiStamp
          label="BUY!"
          className="-top-6 right-5 rotate-12 lg:hidden"
        />
        <div className="flex flex-col items-start gap-4">
          <p
            className={`m-0 rounded-full border-2 border-(--ku-ink) bg-(--ku-highlight) px-3 py-1 text-xs leading-[1.4] font-extrabold text-(--ku-ink) ${BODY_FONT}`}
          >
            {t('event.kurumi.hero.eyebrow')}
          </p>
          <h1
            className={`m-0 text-[38px] leading-[1.15] break-keep text-(--ku-primary) [-webkit-text-stroke:4px_var(--ku-ink)] [paint-order:stroke_fill] [text-shadow:3px_3px_0_var(--ku-ink)] md:text-[60px] md:[-webkit-text-stroke:6px_var(--ku-ink)] ${DISPLAY_FONT}`}
          >
            {title}
          </h1>
          <p
            className={`m-0 text-[15px] leading-normal font-medium break-keep text-(--ku-ink) md:text-lg ${BODY_FONT}`}
          >
            {lead}
          </p>
          <CoverShare title={title} description={lead} onNotify={onNotify} />
        </div>
        <CharacterSlot />
      </div>
    </div>
  )
}

/**
 * 표지 그림 — 『FX 전사 쿠루미』 공식 키 비주얼(TMDB backdrop, 출처는 맨 아래 출처 줄). 원본 크기를
 * `width`·`height`로 주어 받기 전에 자리를 잡고, 첫 화면에 보이니 미루지 않고 곧바로 받는다.
 */
const COVER_ART = {
  src: '/images/event/kurumi/cover-backdrop.webp',
  width: 1200,
  height: 675,
} as const

/**
 * 캐릭터 자리 — 다른 A 카드와 같은 스티커 틀(2.5 먹 테두리 · 반경 20 · 5,5 그림자)에 표지 그림을 채운다.
 * 아래에서 올려다본 구도라 그림을 키우고(휴대폰 1.5배 · 데스크톱 1.4배) 위쪽(얼굴·휴대폰·캔들)에 맞춰,
 * 틀이 가슴 아래를 잘라 낸다. 태블릿 폭(md~lg)은 틀이 가로로 길어져 키우지 않아도 위쪽만 보인다. 캔들 6개
 * 장식은 오른쪽 아래 구석 스티커 배지로 그림 위에 얹는다.
 */
function CharacterSlot() {
  const { t } = useTranslation()
  const name = useKurumiName()

  return (
    <div className="relative">
      <KurumiStamp
        label="BUY!"
        className="top-3 right-[67px] hidden rotate-12 lg:block"
      />
      <KurumiStamp
        label="SELL!"
        className="-bottom-2 -left-9.5 hidden -rotate-10 lg:block"
      />
      <div className={`h-50 overflow-hidden lg:h-90 ${CARD}`}>
        <img
          src={COVER_ART.src}
          width={COVER_ART.width}
          height={COVER_ART.height}
          alt={t('event.kurumi.hero.imageAlt', { name })}
          loading="eager"
          decoding="async"
          className="size-full origin-[33%_15%] scale-150 object-cover object-[33%_15%] md:scale-100 lg:scale-140"
        />
      </div>
      <span
        aria-hidden="true"
        className="absolute -right-2 -bottom-3 z-10 origin-bottom-right scale-75 rounded-[14px] border-[2.5px] border-(--ku-ink) bg-(--ku-surface) px-2.5 py-1.5 shadow-(--ku-shadow-3) lg:-right-3 lg:-bottom-4 lg:scale-100"
      >
        <CandleCluster />
      </span>
    </div>
  )
}
