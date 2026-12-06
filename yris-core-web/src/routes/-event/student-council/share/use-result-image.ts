import { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import type { Heroine } from '../quiz-data'
import { resultCardOf, resultImageFileName } from './result-card'
import type { CreateResultImage, ResultCard } from './result-card'

export type ResultImageStatus = 'pending' | 'ready' | 'failed'

interface Settled {
  key: string
  file: File | null
}

/**
 * 결과 카드 PNG를 미리 만들어 둔다 — 결과 공유 카드가 뜰 때 만들기 시작하고, 「이미지 저장」은 다 만든 파일만 쓴다.
 * 공유 창은 누른 직후에만 열리므로(특히 iOS) 누른 뒤에 만들기를 기다리면 거절된다.
 *
 * 만든 파일은 카드 내용(결과·언어)마다 하나다 — 내용이 바뀌면 새로 만든다. 실패하면 `retry`가 다시 만든다.
 */
export function useResultImage(
  heroine: Heroine,
  createImage: CreateResultImage,
) {
  const { t } = useTranslation()
  const [attempt, setAttempt] = useState(0)
  const [settled, setSettled] = useState<Settled | null>(null)
  // 카드 내용을 글자로 묶어 둔다 — 같은 내용이면 다시 만들지 않는다.
  const cardKey = JSON.stringify(resultCardOf(heroine, t))
  const key = `${cardKey}#${attempt}`

  useEffect(() => {
    let isCurrent = true
    const card = JSON.parse(cardKey) as ResultCard
    createImage(card).then(
      (blob) => {
        if (!isCurrent) return
        const file = new File([blob], resultImageFileName(card.heroineId), {
          type: 'image/png',
        })
        setSettled({ key: `${cardKey}#${attempt}`, file })
      },
      () => {
        if (isCurrent) setSettled({ key: `${cardKey}#${attempt}`, file: null })
      },
    )
    return () => {
      isCurrent = false
    }
  }, [attempt, cardKey, createImage])

  const current = settled?.key === key ? settled : null
  const status: ResultImageStatus =
    current === null ? 'pending' : current.file === null ? 'failed' : 'ready'

  return {
    status,
    file: current?.file ?? null,
    retry: () => setAttempt((count) => count + 1),
  }
}
