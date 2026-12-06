import { Button } from '@astryxdesign/core'

interface PublishBarProps {
  /** 반영 대상 층의 이름 — 확인 문구와 상태 줄에 함께 쓴다. */
  layerName: string
  dirty: boolean
  blockCount: number
  /** 마지막으로 반영된 시각. 아직 한 번도 반영되지 않았으면 null이다. */
  publishedAt: string | null
  isPublishing: boolean
  failure: string | null
  onPublish: () => void
  /** 회차 층에서만 온다 — 작품 기본은 되돌릴 상위 층이 없다. */
  onRevert?: () => void
  canRevert: boolean
}

/**
 * 반영 막대 (Figma `06.1A` 카드 바닥 · FR-13·FR-14·FR-16 · 케이스 11·12·16·17).
 *
 * **서버로 보내는 버튼이 반영 하나다** — 편집본을 서버에 저장하는 조작이 없다(SD-14). 시안에는
 * 「편집본 저장」이 함께 그려져 있으나 그 결정이 뒤집힌 뒤의 잔재라 세우지 않는다(2026-08-25 확인).
 *
 * 상태 문구가 둘뿐인 것도 그래서다 — 서버가 아는 상태는 「반영됨」 하나이고, 「저장하지 않은 편집이
 * 있습니다」는 화면만 아는 사실이다.
 */
export function PublishBar({
  layerName,
  dirty,
  blockCount,
  publishedAt,
  isPublishing,
  failure,
  onPublish,
  onRevert,
  canRevert,
}: PublishBarProps) {
  return (
    <section
      aria-label={`${layerName} 반영`}
      className="border-border flex flex-col gap-3 border-t px-5 py-4"
    >
      <div className="flex items-center justify-between gap-4">
        <div className="flex flex-col gap-0.5">
          <p className="text-primary text-[13px] font-bold">
            {dirty ? '저장하지 않은 편집이 있습니다.' : '반영됨'}
          </p>
          <p className="text-secondary text-[12px]">
            {dirty
              ? `반영하면 블록 ${blockCount}개가 사용자 화면에 적용됩니다.`
              : publishedAt
                ? `마지막 반영 ${new Date(publishedAt).toLocaleString('ko-KR')}`
                : '아직 반영된 구성이 없습니다.'}
          </p>
        </div>
        <div className="flex shrink-0 items-center gap-2">
          {onRevert && (
            <Button
              variant="secondary"
              size="sm"
              label="상속으로 되돌리기"
              isDisabled={!canRevert || isPublishing}
              onClick={onRevert}
            />
          )}
          <Button
            variant="primary"
            size="sm"
            label="변경사항 반영"
            isDisabled={!dirty || isPublishing}
            onClick={onPublish}
          />
        </div>
      </div>
      {failure && (
        <p role="alert" className="text-error text-[12px]">
          {failure}
        </p>
      )}
    </section>
  )
}
