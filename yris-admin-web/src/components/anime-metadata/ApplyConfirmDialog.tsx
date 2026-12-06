import { Button, Dialog, DialogHeader } from '@astryxdesign/core'
import type { EpisodeMetadataRow } from '@/schemas/anime-metadata'
import type { ApplyPreview } from './apply-preview'
import { applyTargetCount } from './apply-preview'

interface ApplyConfirmDialogProps {
  preview: ApplyPreview
  isSubmitting: boolean
  onConfirm: () => void
  onClose: () => void
}

/**
 * 반영 확인 — 덮이는 값과 반영할 수 없는 행을 실행 **전에** 세운다.
 *
 * 요약의 재료는 이미 받은 회차 목록이다(ARCH §6 D-8). 미리보기 전용 조회를 부르지 않으므로
 * 이 대화가 뜬 사이 목록이 바뀌었다면 요약과 결과가 어긋날 수 있다 — 그때는 실행 응답의 행별
 * 결과가 최종 사실이다.
 */
export function ApplyConfirmDialog({
  preview,
  isSubmitting,
  onConfirm,
  onClose,
}: ApplyConfirmDialogProps) {
  const targetCount = applyTargetCount(preview)

  return (
    <Dialog
      isOpen
      width={560}
      // 백드롭 클릭으로 닫히지 않게 form을 쓴다 — ESC는 살려 둔다. 어느 쪽이든 취소다.
      purpose="form"
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <DialogHeader title="수집분 운영 DB 반영" />

      <div className="flex flex-col gap-4">
        <p className="text-primary text-[14px]">
          {`새로 채울 ${preview.fillRows.length}건 · 덮어쓸 ${preview.overwriteRows.length}건 · 회차가 없어 반영 불가 ${preview.blockedCount}건`}
        </p>

        {preview.overwriteRows.length > 0 && (
          <div className="flex flex-col gap-2">
            <h3 className="text-primary text-[13px] font-bold">
              덮어쓸 값(옛값 → 새값)
            </h3>
            <ul className="flex max-h-[240px] flex-col gap-1 overflow-y-auto">
              {preview.overwriteRows.map((row) => (
                <li
                  key={row.episodeOrdinal}
                  className="text-secondary text-[13px]"
                >
                  {describeOverwrite(row)}
                </li>
              ))}
            </ul>
          </div>
        )}

        <div className="flex justify-end gap-2">
          {/* Astryx Button은 `label`이 필수다 — 접근 가능 이름을 children에 맡기지 않는다. */}
          <Button variant="secondary" label="취소" onClick={onClose} />
          <Button
            variant="primary"
            label={`${targetCount}건 반영`}
            isLoading={isSubmitting}
            onClick={onConfirm}
          />
        </div>
      </div>
    </Dialog>
  )
}

/**
 * 한 행의 덮어쓰기 요약. 갈린 언어만 적는다 — 같은 값까지 늘어놓으면 무엇이 바뀌는지 묻힌다.
 *
 * 운영 DB 값이 비어 있는 언어는 「(없음)」으로 적는다. 그 칸은 덮어쓰기가 아니라 채우기지만,
 * 반영 상태는 행 단위라 갈린 행 안에 그런 칸이 섞일 수 있다.
 */
function describeOverwrite(row: EpisodeMetadataRow) {
  const parts = (['en', 'ko'] as const)
    .filter((field) => row.collected[field].value !== row.serving[field])
    .map(
      (field) =>
        `${field === 'en' ? 'EN' : 'KO'} ${row.serving[field] ?? '(없음)'} → ${row.collected[field].value ?? '(없음)'}`,
    )
  return `${row.episodeOrdinal}화 · ${parts.join(' · ')}`
}
