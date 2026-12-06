import { Button, Dialog, DialogHeader } from '@astryxdesign/core'
import type { ReviewViewSummary } from '@/schemas/review'
import { describeBlockType } from './block-types'

interface BatchApproveModalProps {
  boundary: number
  lang: string
  /** 서버가 자격을 판정한 행만 들어온다 — 화면이 규칙을 다시 세우지 않는다. */
  targets: ReviewViewSummary[]
  isSubmitting: boolean
  onConfirm: () => void
  onClose: () => void
}

/** 일괄 승인 확인 모달 — 대상 목록과 건수를 보이고, 확정하면 한 번의 호출로 전량을 올린다. */
export function BatchApproveModal({
  boundary,
  lang,
  targets,
  isSubmitting,
  onConfirm,
  onClose,
}: BatchApproveModalProps) {
  return (
    <Dialog
      isOpen
      // 백드롭 클릭으로 닫히지 않게 form을 쓴다 — ESC는 살려 둔다. 어느 쪽이든 취소다.
      purpose="form"
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <DialogHeader
        title={`일괄 승인 — ${boundary}화 · ${lang.toUpperCase()}`}
      />

      <div className="flex flex-col gap-3">
        <p className="text-secondary text-[13px]">
          이 경계·언어에서 자격 있는 뷰를 한 번에 승인합니다. 대상은 서버가
          자격을 판정한 행입니다.
        </p>

        <ul className="flex flex-col gap-1">
          {targets.map((target) => (
            <li
              key={target.viewKey}
              className="bg-muted text-primary rounded-[8px] px-3 py-2 text-[13px]"
            >
              {describeBlockType(target.blockType)}
            </li>
          ))}
        </ul>

        <p className="text-secondary text-[12px]">
          실패(409 — 전량 무효)면 안내 후 목록·상세를 재조회합니다
        </p>

        <div className="flex justify-end gap-2">
          {/* Astryx Button은 `label`이 필수다 — 접근 가능 이름을 children에 맡기지 않는다. */}
          <Button variant="secondary" label="닫기" onClick={onClose} />
          <Button
            variant="primary"
            label={`${targets.length}건 일괄 승인`}
            isLoading={isSubmitting}
            onClick={onConfirm}
          />
        </div>
      </div>
    </Dialog>
  )
}
