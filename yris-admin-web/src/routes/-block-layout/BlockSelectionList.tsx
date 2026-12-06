import { useState } from 'react'
import { CheckboxInput } from '@astryxdesign/core'
import type { BlockRow, BlockType } from '@/schemas/block-layout'
import { blockLabel } from '@/lib/block-labels'

interface BlockSelectionListProps {
  /** 서버가 내린 10행 — 생성 여부의 원천이고 순서가 미선택 묶음의 순서다. */
  blocks: BlockRow[]
  /** 지금 편집 중인 선택을 자리 순으로. */
  selected: BlockType[]
  onToggle: (blockType: BlockType) => void
  /** 드래그·화살표가 같은 결과에 닿는다 — 둘 다 이 하나로 들어온다. */
  onMove: (from: number, to: number) => void
  /** 읽기 전용 — 상속 중인 회차의 작품 기본 구성을 보여 줄 때. */
  readOnly?: boolean
}

/**
 * 표준 10종을 두 묶음으로 세운다 (Figma `06.1A` 「블록 선택과 노출 순서」 · 케이스 1~10).
 *
 * **10종이 언제나 전부 보인다.** 고르지 않은 블록도 자기 줄을 가지므로 어드민이 「무엇을 고를 수
 * 있는가」를 따로 묻지 않는다.
 *
 * 순서 조작이 <strong>드래그와 화살표 둘</strong>인 것은 접근성 요구다 — 드래그만 두면 키보드만
 * 쓰는 어드민이 순서를 바꿀 수 없다. 그래서 화살표만으로 같은 결과에 닿아야 한다.
 *
 * 방금 옮긴 줄에 코랄 레일을 세우는 것도 시안이다 — 화살표를 연달아 누를 때 <strong>어느 줄이
 * 내 손을 따라오고 있는지</strong>가 순서 값만으로는 눈에 안 들어온다.
 */
export function BlockSelectionList({
  blocks,
  selected,
  onToggle,
  onMove,
  readOnly = false,
}: BlockSelectionListProps) {
  // 끌고 있는 줄의 자리. dataTransfer 대신 상태로 드는 것은 그 편이 되돌리기 쉽고,
  // 브라우저마다 다른 직렬화 규칙에 기대지 않기 때문이다.
  const [draggingFrom, setDraggingFrom] = useState<number | null>(null)
  const [lastMoved, setLastMoved] = useState<BlockType | null>(null)

  const unselected = blocks.filter(
    (block) => !selected.includes(block.blockType),
  )

  function move(from: number, to: number) {
    setLastMoved(selected[from] ?? null)
    onMove(from, to)
  }

  return (
    <div className="flex flex-col">
      <ol aria-label="선택된 블록">
        {selected.length === 0 && (
          <li className="text-secondary border-border border-t px-5 py-6 text-[13px]">
            아직 고른 블록이 없습니다. 아래 미선택 블록에서 체크해 추가하세요.
          </li>
        )}
        {selected.map((blockType, index) => (
          <li
            key={blockType}
            draggable={!readOnly}
            onDragStart={() => setDraggingFrom(index)}
            onDragOver={(event) => event.preventDefault()}
            onDrop={() => {
              if (draggingFrom !== null) move(draggingFrom, index)
              setDraggingFrom(null)
            }}
            onDragEnd={() => setDraggingFrom(null)}
            className={`border-border flex items-center gap-3 border-t border-l-[3px] py-3 pr-5 pl-[17px] ${
              lastMoved === blockType
                ? 'border-l-brand-coral bg-brand-coral-soft'
                : 'border-l-transparent'
            }`}
          >
            <span
              className="text-secondary bg-muted flex h-6 w-6 shrink-0 items-center justify-center rounded-[8px] text-[12px] tabular-nums"
              aria-hidden="true"
            >
              {index + 1}
            </span>
            <span className="flex flex-1 flex-col gap-0.5">
              <CheckboxInput
                label={blockLabel(blockType)}
                value
                isDisabled={readOnly}
                onChange={() => onToggle(blockType)}
              />
              {/* 블록 종류 원문 — 계약·로그·파이프라인이 쓰는 이름이라 한글 이름 옆에 함께 둔다. */}
              <span className="text-secondary pl-7 text-[12px]">
                {blockType}
              </span>
            </span>
            <ArrowButton
              direction="up"
              label={`${blockLabel(blockType)} 위로`}
              disabled={readOnly || index === 0}
              onClick={() => move(index, index - 1)}
            />
            <ArrowButton
              direction="down"
              label={`${blockLabel(blockType)} 아래로`}
              disabled={readOnly || index === selected.length - 1}
              onClick={() => move(index, index + 1)}
            />
          </li>
        ))}
      </ol>

      <section
        aria-label="선택되지 않은 블록"
        className="border-border bg-muted flex flex-col gap-3 border-t px-5 py-4"
      >
        <div className="flex items-baseline justify-between">
          <h3 className="text-primary text-[13px] font-bold">미선택 블록</h3>
          <span className="text-secondary text-[12px]">
            {unselected.length}개
          </span>
        </div>
        <ul className="grid grid-cols-2 gap-2">
          {unselected.map((block) => (
            <li
              key={block.blockType}
              className="border-border bg-surface flex flex-col gap-0.5 rounded-[10px] border px-3 py-2.5"
            >
              <CheckboxInput
                label={blockLabel(block.blockType)}
                value={false}
                // 미생성 블록은 고를 수 없다. 화면의 잠금은 표시이고, 실제 거절은 서버가 409로 한다.
                isDisabled={readOnly || !block.generated}
                onChange={() => onToggle(block.blockType)}
              />
              {/* 선택돼 있지 않은 사유를 구분해 적는다 — 「고르지 않았다」와 「고를 수 없다」는 다르다. */}
              <span className="text-secondary pl-7 text-[12px]">
                {block.generated ? '생성됨' : '생성 안 됨 · 파이프라인 미산출'}
              </span>
            </li>
          ))}
        </ul>
      </section>
    </div>
  )
}

interface ArrowButtonProps {
  direction: 'up' | 'down'
  label: string
  disabled: boolean
  onClick: () => void
}

/** 순서 화살표. 시안의 조형이 테두리 있는 정사각 아이콘 버튼이라 astryx Button을 쓰지 않는다. */
function ArrowButton({
  direction,
  label,
  disabled,
  onClick,
}: ArrowButtonProps) {
  return (
    <button
      type="button"
      aria-label={label}
      disabled={disabled}
      onClick={onClick}
      className="border-border bg-surface text-primary flex h-8 w-8 shrink-0 items-center justify-center rounded-[8px] border text-[13px] disabled:opacity-30"
    >
      <span aria-hidden="true">{direction === 'up' ? '↑' : '↓'}</span>
    </button>
  )
}
