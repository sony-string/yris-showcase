import { useEffect, useId, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { useKurumiName } from '../kurumi-name'
import { BODY_FONT, CARD, DISPLAY_FONT } from '../kurumi-theme'
import { INTERRUPT_ART } from './trade-art'
import type { TradeCharacter } from './trade-characters'
import { POP, POP_TIMING } from './trade-fx'
import { TradeButton } from './TradeButton'
import { useEnterAnimation } from './use-fx-animation'

/** 문이 쾅 — 창이 위에서 떨어져 덜컹 내려앉는다. */
const JOLT: Keyframe[] = [
  { transform: 'translateY(-40px) rotate(-3deg)', opacity: 0 },
  { transform: 'translateY(6px) rotate(1.5deg)', opacity: 1, offset: 0.55 },
  { transform: 'translateY(-3px) rotate(-0.8deg)', offset: 0.78 },
  { transform: 'translateY(0) rotate(0deg)', opacity: 1 },
]
const JOLT_TIMING: KeyframeAnimationOptions = {
  duration: 380,
  easing: 'ease-out',
}

type AlertPart = 'title' | 'body' | 'action' | 'imageAlt'

/** 창 문구 키 — 쿠루미는 예전 `board.dad.*`(누름 버튼은 `hide`), 다른 인물은 `board.interrupt.<인물>.*`. */
function alertKeyOf(character: TradeCharacter, part: AlertPart): string {
  if (character === 'kurumi') {
    return `event.kurumi.trade.board.dad.${part === 'action' ? 'hide' : part}`
  }
  return `event.kurumi.trade.board.interrupt.${character}.${part}`
}

interface TradeDadAlertProps {
  character: TradeCharacter
  /** 남은 시간 비율(1 → 0). */
  remaining: number
  isReducedMotion: boolean
  onHide: () => void
}

/**
 * 「아빠 귀가!」 — 거래 화면을 덮는 창. 2초 안에 「폰 숨기기」를 못 누르면 손이 미끄러져 물타기가 한 번 들어간다
 * (작품의 아버지 몰래 거래 개그). 뜨면 초점을 숨기기 버튼으로 옮겨 키보드로도 바로 누를 수 있다. 남은 시간은 틱마다
 * 줄어드는 막대다(움직이는 효과가 아니라 값이다). 창은 덜컹 내려앉고 위에 「철컥…」 의성어가 뜬다(장식이라 화면
 * 읽기에서 숨김, 움직임 줄이기면 글자만 멈춘 채).
 *
 * 다른 인물 판은 규칙이 같고 끼어드는 사람·문구·그림·의성어만 다르다(모치코 판 쿠루미의 전화, 메부키 판 야스코,
 * 야스코 판 메부키 — `board.interrupt.<인물>.*`). 쿠루미 판은 예전 `board.dad.*` 그대로다.
 */
export function TradeDadAlert({
  character,
  remaining,
  isReducedMotion,
  onHide,
}: TradeDadAlertProps) {
  const { t } = useTranslation()
  const name = useKurumiName()
  const titleId = useId()
  const bodyId = useId()
  const containerRef = useRef<HTMLDivElement>(null)
  const joltRef = useEnterAnimation<HTMLDivElement>(
    JOLT,
    JOLT_TIMING,
    isReducedMotion,
  )
  const sfxRef = useEnterAnimation<HTMLParagraphElement>(
    POP,
    POP_TIMING,
    isReducedMotion,
  )

  useEffect(() => {
    containerRef.current?.querySelector('button')?.focus()
  }, [])

  return (
    <div className="absolute inset-0 z-20 flex flex-col items-center justify-center gap-3 bg-(--ku-ink)/55 px-4">
      <p
        ref={sfxRef}
        aria-hidden="true"
        data-fx="dad-sfx"
        className={`m-0 rotate-[-8deg] text-5xl leading-none text-(--ku-highlight) [-webkit-text-stroke:3px_var(--ku-ink)] [paint-order:stroke_fill] md:text-6xl ${DISPLAY_FONT}`}
      >
        {character === 'kurumi'
          ? t('event.kurumi.trade.fx.dadSfx')
          : t(`event.kurumi.trade.board.interrupt.${character}.sfx`)}
      </p>
      <div ref={joltRef} className="flex w-full justify-center">
        <div
          ref={containerRef}
          role="alertdialog"
          aria-modal="true"
          aria-labelledby={titleId}
          aria-describedby={bodyId}
          className={`flex w-full max-w-90 flex-col items-center gap-3 p-5 text-center ${CARD} ${BODY_FONT}`}
        >
          <img
            src={INTERRUPT_ART[character]}
            alt={t(alertKeyOf(character, 'imageAlt'), { name })}
            width={360}
            height={360}
            className="size-28 rounded-2xl border-[2.5px] border-(--ku-ink) object-cover"
          />
          <h2
            id={titleId}
            className={`m-0 text-3xl leading-none text-(--ku-danger) ${DISPLAY_FONT}`}
          >
            {t(alertKeyOf(character, 'title'), { name })}
          </h2>
          <p id={bodyId} className="m-0 text-sm font-extrabold">
            {t(alertKeyOf(character, 'body'), { name })}
          </p>
          <div className="h-3 w-full overflow-hidden rounded-full border-2 border-(--ku-ink) bg-(--ku-bg)">
            <div
              className="h-full bg-(--ku-danger)"
              style={{ width: `${Math.max(remaining, 0) * 100}%` }}
            />
          </div>
          <TradeButton
            label={t(alertKeyOf(character, 'action'), { name })}
            tone="alert"
            className="w-full"
            onClick={onHide}
          />
        </div>
      </div>
    </div>
  )
}
