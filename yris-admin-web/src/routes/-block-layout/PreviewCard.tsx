import { useState } from 'react'
import type { BlockType } from '@/schemas/block-layout'
import { blockLabel } from '@/lib/block-labels'

interface PreviewCardProps {
  /** 지금 화면이 들고 있는 편집본. */
  draft: BlockType[]
  /** 지금 사용자에게 나가고 있는 구성. */
  published: BlockType[]
  /** 「노출 편집본 · 작품 기본」의 뒷말 — 회차 층이면 「742화」. */
  layerName: string
  /** 어느 회차·언어를 기준으로 본 것인지. 시안의 「최신 회차 기준 · KO」 자리다. */
  basis: string
}

type Side = 'draft' | 'published'

/**
 * 사용자 노출 미리보기 (Figma `06.1A` 「USER VIEW PREVIEW」 · FR-12 · 케이스 18·19).
 *
 * **좌우로 동시에 펼치지 않고 같은 자리에서 갈아 끼운다** — 시안이 그 형태로 확정됐다. 블록 이름과
 * 순서 수준이면 충분하고, 그래서 <strong>기준 회차를 고르는 장치가 없다</strong>: 편집본은 화면이
 * 들고 있고 게시본은 조회 응답 하나로 온다.
 *
 * 시안 아래쪽의 「설정 순서대로 전체 렌더」는 시안 자체가 (P2)로 적어 둔 뒷순위이고 `PRD-FDH-145`
 * FR-17이 별도 슬라이스로 뺐다 — 이 카드는 칩 목록까지만 세운다.
 */
export function PreviewCard({
  draft,
  published,
  layerName,
  basis,
}: PreviewCardProps) {
  const [side, setSide] = useState<Side>('draft')
  const shown = side === 'draft' ? draft : published

  return (
    <section
      aria-label="사용자 노출 미리보기"
      className="border-border bg-surface flex flex-col rounded-[16px] border"
    >
      <div className="flex items-start justify-between gap-4 px-5 pt-5 pb-4">
        <div className="flex flex-col gap-1">
          <p className="text-brand-coral text-[10px] font-bold tracking-[1.5px]">
            USER VIEW PREVIEW
          </p>
          <h2 className="text-primary text-[17px] font-bold">
            {side === 'draft' ? '노출 편집본' : '현재 게시본'} · {layerName}
          </h2>
        </div>
        <div
          role="group"
          aria-label="노출 미리보기 범위"
          className="bg-muted flex shrink-0 gap-0.5 rounded-[8px] p-0.5"
        >
          <SideButton
            label="편집본"
            active={side === 'draft'}
            onClick={() => setSide('draft')}
          />
          <SideButton
            label="현재 게시본"
            active={side === 'published'}
            onClick={() => setSide('published')}
          />
        </div>
      </div>

      <div className="border-border flex items-center justify-between border-t px-5 py-2.5">
        <span className="text-secondary text-[12px]">{basis}</span>
        <span className="text-primary text-[13px] font-bold tabular-nums">
          {shown.length}개 노출
        </span>
      </div>

      {shown.length === 0 ? (
        <p className="text-secondary px-5 py-6 text-[13px]">
          세울 블록이 없습니다.
        </p>
      ) : (
        <ol className="grid grid-cols-2 gap-2 px-5 py-4">
          {shown.map((blockType, index) => (
            <li
              key={blockType}
              className="border-border flex items-center gap-2 rounded-[10px] border px-3 py-2.5"
            >
              <span
                className="text-secondary bg-muted flex h-6 w-6 shrink-0 items-center justify-center rounded-[8px] text-[12px] tabular-nums"
                aria-hidden="true"
              >
                {index + 1}
              </span>
              <span className="text-primary truncate text-[13px]">
                {blockLabel(blockType)}
              </span>
            </li>
          ))}
        </ol>
      )}
    </section>
  )
}

function SideButton({
  label,
  active,
  onClick,
}: {
  label: string
  active: boolean
  onClick: () => void
}) {
  return (
    <button
      type="button"
      aria-pressed={active}
      onClick={onClick}
      className={`rounded-[6px] px-2.5 py-1 text-[12px] ${
        active
          ? 'bg-surface text-primary font-bold'
          : 'text-secondary bg-transparent'
      }`}
    >
      {label}
    </button>
  )
}
