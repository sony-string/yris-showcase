import { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { PREVIEW_TYPES } from './watch-type-data'
import { TypeEmblem } from './TypeEmblem'

/** 그림이 넘어가는 간격(ms) — 1.4초 동안 열 번쯤 넘어간다. */
const SHUFFLE_MS = 140

/**
 * 「당신의 시청 유형을 찾는 중…」 — 마지막 답을 고른 뒤 결과로 넘어가기 전 잠깐. 유형 그림이 빠르게 넘어가 뽑기
 * 기계처럼 기대를 올린다. 시작 화면에서 받아 둔 그림 넷을 돌려 쓴다. 움직임 줄이기를 켠 기기에서는 첫 그림에 멈춘다.
 */
export function WatchTypeAnalyzing() {
  const { t } = useTranslation()
  const [index, setIndex] = useState(0)
  const type = PREVIEW_TYPES[index % PREVIEW_TYPES.length]

  useEffect(() => {
    if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) return
    const timer = window.setInterval(
      () => setIndex((current) => current + 1),
      SHUFFLE_MS,
    )
    return () => window.clearInterval(timer)
  }, [])

  return (
    <div
      role="status"
      className="flex flex-col items-center gap-5 py-12 text-center"
    >
      {type !== undefined && <TypeEmblem type={type} size="md" isEager />}
      <p className="text-xl font-black">{t('event.watchType.analyzing')}</p>
    </div>
  )
}
