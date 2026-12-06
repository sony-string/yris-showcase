import type { Ref } from 'react'
import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { PREVIEW_TYPES, QUESTIONS } from './watch-type-data'
import { EV_BUTTON_PRIMARY, EV_EYEBROW } from './watch-type-layout'
import { TypeEmblem } from './TypeEmblem'

interface WatchTypeIntroProps {
  onStart: () => void
  /** 시작 버튼 — 설문 공지가 이 버튼을 덮지 않게 자리를 본다(`useEventNoticeSnackbar`). */
  startButtonRef?: Ref<HTMLButtonElement>
}

// 스티커처럼 번갈아 살짝 기울인다. Tailwind가 찾을 수 있게 클래스를 통째로 적는다.
const TILT_CLASS = ['-rotate-3', 'rotate-2', 'rotate-3', '-rotate-2'] as const

/**
 * 시작 화면 — 유형 그림 넷(2×2, 살짝 기울인 스티커), 눈썹 「나는 어떤 시청자일까?」, 제목, 두 줄 설명, 큰 시작
 * 버튼, 작은 안내. 가운데 정렬 한 단이다. 참여자 수는 두지 않는다 — 셀 서버가 없고, 지어낸 숫자는 두지 않는다.
 */
export function WatchTypeIntro({
  onStart,
  startButtonRef,
}: WatchTypeIntroProps) {
  const { t } = useTranslation()

  return (
    <div className="flex flex-col items-center gap-6 pt-4 text-center">
      <ul
        aria-label={t('event.watchType.intro.previewLabel')}
        className="grid grid-cols-2 gap-3"
      >
        {PREVIEW_TYPES.map((type, index) => (
          <li key={type.code} className={TILT_CLASS[index]}>
            <TypeEmblem type={type} size="md" isEager />
          </li>
        ))}
      </ul>
      <div className="flex flex-col items-center gap-3">
        <span className={EV_EYEBROW}>{t('event.watchType.intro.tag')}</span>
        <h1 className="text-[28px] leading-tight font-black text-balance whitespace-pre-line">
          {t('event.watchType.intro.title')}
        </h1>
        <p className="text-ev-ink-soft text-[15px] leading-relaxed font-bold whitespace-pre-line">
          {t('event.watchType.intro.lead', { count: QUESTIONS.length })}
        </p>
      </div>
      <button
        ref={startButtonRef}
        type="button"
        onClick={onStart}
        className={EV_BUTTON_PRIMARY}
      >
        {t('event.watchType.intro.start')}
      </button>
      <p className="text-ev-ink-soft text-xs font-bold">
        {t('event.watchType.intro.note')}
      </p>
      <Link
        to="/event/watch-type/all"
        className="text-ev-accent text-sm font-black underline underline-offset-4"
      >
        {t('event.watchType.gallery.link')}
      </Link>
    </div>
  )
}
