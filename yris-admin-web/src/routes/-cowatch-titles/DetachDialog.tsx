import { useId } from 'react'
import { Dialog } from '@astryxdesign/core'
import type { CowatchEpisode } from '@/schemas/cowatch-titles'
import { detachCounts } from './display'
import { foundByLabel } from './messages'
import { BUTTON } from './ui'

interface DetachDialogProps {
  netflixTitleId: number
  foundBy: string
  episodes: CowatchEpisode[]
  isSubmitting: boolean
  onConfirm: () => void
  onClose: () => void
}

/** 시안 btn/떼기 — 빨간 바탕 · 흰 글자(#b42318 = red-vivid). */
const DANGER_BUTTON = BUTTON.outlineMd.replace(
  'border-border bg-surface text-primary',
  'border-red-vivid bg-red-vivid text-on-accent',
)

/** 부제의 「… 으로 붙임」 — 「직접 입력으로」·「Wikidata로」. 모르는 값은 「(으)로」. */
function attachedByText(foundBy: string): string {
  if (foundBy === 'MANUAL') return '직접 입력으로 붙임'
  if (foundBy === 'WIKIDATA') return 'Wikidata로 붙임'
  return `${foundByLabel(foundBy)}(으)로 붙임`
}

/**
 * 넷플릭스 작품 떼기 확인(시안 230.2E MODAL) — 부제의 넷플릭스 작품명만 뺀다(LD-3).
 *
 * 영향 목록을 담아 전용 대화상자로 둔다(`ApplyConfirmDialog` 선례). 숫자는 작품 조회에서
 * 센다 — 그 작품이 출처인 칸만, 자동·직접 가리지 않는다(SD-26). 사라짐 표시가 있으면 한 줄 더한다.
 */
export function DetachDialog({
  netflixTitleId,
  foundBy,
  episodes,
  isSubmitting,
  onConfirm,
  onClose,
}: DetachDialogProps) {
  const counts = detachCounts(episodes, 'NETFLIX', String(netflixTitleId))
  const headingId = useId()

  return (
    <Dialog
      isOpen
      width={520}
      padding={6}
      purpose="form"
      aria-labelledby={headingId}
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <div className="flex flex-col gap-[14px]">
        <h2 id={headingId} className="text-primary text-[16px] font-bold">
          이 넷플릭스 작품을 뗄까요?
        </h2>
        <p className="text-secondary text-[11px]">
          {`넷플릭스 ${netflixTitleId} · ${attachedByText(foundBy)}`}
        </p>
        <ul className="bg-muted/50 text-primary flex flex-col gap-2 rounded-[10px] p-[14px] text-[12px]">
          <li>
            {`· 이 작품에서 들어온 링크 ${counts.linked}개를 비운다 — 자동 ${counts.auto} · 직접 ${counts.manual}, 출처를 가리지 않는다`}
          </li>
          {counts.gone > 0 && (
            <li>{`· 사라짐 표시 ${counts.gone}개도 지운다`}</li>
          )}
          <li>· 이 작품은 「넷플릭스 다시 수집」 대상에서 빠진다</li>
          <li>
            · 러닝타임 · 우리 회차 연결 · 다른 넷플릭스 작품의 링크는 그대로다
          </li>
        </ul>
        <p className="text-secondary text-[11px]">
          비운 회차는 맞는 넷플릭스 작품을 붙이면 통산 순서로 다시 채워진다
        </p>
        <div className="flex justify-end gap-2">
          <button type="button" className={BUTTON.outlineMd} onClick={onClose}>
            취소
          </button>
          <button
            type="button"
            className={DANGER_BUTTON}
            disabled={isSubmitting}
            onClick={onConfirm}
          >
            떼기
          </button>
        </div>
      </div>
    </Dialog>
  )
}
