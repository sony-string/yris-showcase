import { useTranslation } from 'react-i18next'
import { useKurumiName } from '../kurumi-name'
import { BODY_FONT, HEAVY_FONT } from '../kurumi-theme'
import { CHARACTER_FACE_ART, MOOD_ART } from './trade-art'
import type { TradeCharacter } from './trade-characters'
import type { Mood, Speech } from './trade-engine'
import { characterKeys } from './trade-format'
import {
  BOUNCE,
  BOUNCE_TIMING,
  TREMBLE,
  TREMBLE_TIMING,
  type KurumiFaceFx,
} from './trade-fx'
import { useLoopAnimation } from './use-fx-animation'

/** 표정 딱지 색 — 그림이 한 장인 인물만 단다(쿠루미는 표정 그림이 다섯 장). */
const BADGE_TONE: Record<Mood, string> = {
  jackpot: 'bg-(--ku-highlight) text-(--ku-ink)',
  hopeful: 'bg-(--ku-primary) text-(--ku-ink)',
  uneasy: 'bg-(--ku-stripe) text-(--ku-ink)',
  horrified: 'bg-(--ku-secondary) text-(--ku-ink)',
  meltdown: 'bg-(--ku-ink) text-(--ku-surface)',
}

interface TradeKurumiTalkProps {
  character: TradeCharacter
  mood: Mood
  speech: Speech
  fx: KurumiFaceFx
  isReducedMotion: boolean
}

/**
 * 인물 얼굴과 말풍선. 쿠루미는 손익 5단계 표정 그림, 다른 인물은 얼굴 한 장에 작은 표정 딱지
 * (「두근」·「멘붕」 등, 그림 설명이 표정을 말하므로 딱지는 화면 읽기에서 숨김)가 붙는다. 대사는 엔진이 사건(진입·속보·
 * 끼어들기·마진콜 등)마다 고르고, 쿠루미 아닌 인물은 `line.<인물>.*`에서 읽는다. 말풍선은 자주 바뀌어 화면 읽기에
 * 실시간으로 읽히지 않게 둔다(읽을 수는 있다). 얼굴은 개부자 임박이면 통통 튀고 마진콜이면 덜덜 떤다(움직임
 * 줄이기면 가만히).
 */
export function TradeKurumiTalk({
  character,
  mood,
  speech,
  fx,
  isReducedMotion,
}: TradeKurumiTalkProps) {
  const { t } = useTranslation()
  const name = useKurumiName()
  const faceRef = useLoopAnimation<HTMLImageElement>(
    fx === 'tremble' ? TREMBLE : fx === 'bounce' ? BOUNCE : null,
    fx === 'tremble' ? TREMBLE_TIMING : BOUNCE_TIMING,
    isReducedMotion,
  )
  const isKurumi = character === 'kurumi'
  const line = `${speech.category}.${speech.index}`

  return (
    <figure className={`m-0 flex items-center gap-3 ${BODY_FONT}`}>
      <span className="relative shrink-0">
        <img
          ref={faceRef}
          src={isKurumi ? MOOD_ART[mood] : CHARACTER_FACE_ART[character]}
          alt={
            isKurumi
              ? t(`event.kurumi.trade.face.${mood}`, { name })
              : t(`event.kurumi.trade.face.${character}.${mood}`)
          }
          data-mood={mood}
          data-fx-face={fx ?? undefined}
          width={360}
          height={360}
          className="block size-20 rounded-2xl border-[2.5px] border-(--ku-ink) bg-(--ku-surface) object-cover shadow-(--ku-shadow-3) md:size-24"
        />
        {!isKurumi && (
          <span
            aria-hidden="true"
            data-mood-badge={mood}
            className={`absolute -right-2 -bottom-2 flex min-w-9 items-center justify-center rounded-full border-2 border-(--ku-ink) px-1.5 py-1 text-[11px] leading-none whitespace-nowrap shadow-(--ku-shadow-3) ${BADGE_TONE[mood]} ${HEAVY_FONT}`}
          >
            {t(
              characterKeys(`event.kurumi.trade.face.badge.${mood}`, character),
            )}
          </span>
        )}
      </span>
      <figcaption className="relative min-w-0 flex-1 rounded-2xl border-[2.5px] border-(--ku-ink) bg-(--ku-surface) px-3.5 py-2.5 text-[15px] leading-snug font-extrabold break-keep text-(--ku-ink) md:text-base">
        <span className="sr-only">
          {isKurumi
            ? t('event.kurumi.trade.board.speechLabel', { name })
            : t('event.kurumi.trade.board.speechLabelCharacter', {
                character: t(`event.kurumi.trade.character.${character}.name`, {
                  name,
                }),
              })}
          :{' '}
        </span>
        {/* 말풍선 꼬리 — 얼굴 쪽 왼편 가운데. */}
        <span
          aria-hidden="true"
          className="absolute top-1/2 -left-2.5 size-4 -translate-y-1/2 rotate-45 border-b-[2.5px] border-l-[2.5px] border-(--ku-ink) bg-(--ku-surface)"
        />
        <span className="relative">
          {isKurumi
            ? t(`event.kurumi.trade.line.${line}`, { name })
            : t(`event.kurumi.trade.line.${character}.${line}`, { name })}
        </span>
      </figcaption>
    </figure>
  )
}
