import { useRef, useState } from 'react'
import type { DragEvent } from 'react'
import type { CurationSection } from '@/schemas/curation'
import { CURATION_MESSAGES } from './messages'
import {
  moveIntoArchive,
  moveIntoPublished,
  rowChangeOf,
  stepRow,
} from './pending-composition'
import { SectionRow } from './SectionRow'

interface CompositionZonesProps {
  publishedRows: CurationSection[]
  archivedRows: CurationSection[]
  composition: number[]
  currentPublished: number[]
  selectedSectionId: number | null
  showPublished: boolean
  showArchived: boolean
  onSelectSection: (sectionId: number) => void
  onCompositionChange: (next: number[]) => void
}

/**
 * 게시 구역과 보관 구역. 두 구역 사이로 행을 끌어 놓으면 포함·보관이 전환되고, 게시 구역
 * 안에서는 지나가는 자리로 곧바로 끼어들어 순서가 바뀐다 — 어느 쪽이든 보류로만 모였다가
 * 반영에서 한 번에 적용된다.
 *
 * 같은 구역 안의 순서만 지나가는 동안(dragover) 잡고, 구역을 건너는 이동은 놓는 순간에만
 * 적용한다. 건너는 이동을 미리 적용하면 끌고 있던 행이 다른 목록으로 옮겨 붙으면서 원래
 * 노드가 사라지고, 브라우저가 그 끌기를 끝맺지 못해 다음 끌기가 시작되지 않는다(실측).
 *
 * 놓는 순간의 처리는 행이 먼저 가져가고 구역까지 올라가지 않는다. 행 위에 놓았는데 구역이
 * 한 번 더 옮기면, 눈으로 맞춰 둔 자리가 맨 끝으로 튄다.
 */
export function CompositionZones({
  publishedRows,
  archivedRows,
  composition,
  currentPublished,
  selectedSectionId,
  showPublished,
  showArchived,
  onSelectSection,
  onCompositionChange,
}: CompositionZonesProps) {
  const [draggingId, setDraggingId] = useState<number | null>(null)
  const droppedComposition = useRef<number[] | null>(null)

  /**
   * 놓는 순간에는 끌던 행을 실어 온 값에서 되찾는다 — 기억해 둔 값이 아직 갱신되지 않았어도
   * 실어 온 값은 이 사건 안에서 언제나 사실이다.
   */
  function droppedSectionId(event: DragEvent<HTMLElement>) {
    const carried = Number(event.dataTransfer.getData('text/plain'))
    if (Number.isInteger(carried) && carried > 0) return carried
    return draggingId
  }

  /**
   * 놓기는 결과만 적어 두고, 실제 이동은 끌기가 끝난 뒤에 한다.
   *
   * 구역을 건너는 이동은 행을 다른 목록으로 옮겨 붙이는 일이라 끌던 손잡이가 통째로 사라진다.
   * 브라우저가 아직 끌기를 정리하는 중에 그것이 사라지면 그다음 끌기가 시작되지 않는다(실측).
   */
  function applyDrop(
    event: DragEvent<HTMLElement>,
    toComposition: (sectionId: number) => number[],
  ) {
    event.preventDefault()
    // 행이 받은 놓기는 구역까지 올려 보내지 않는다 — 구역이 한 번 더 옮기면 자리가 튄다.
    event.stopPropagation()
    const sectionId = droppedSectionId(event)
    if (sectionId === null) return
    droppedComposition.current = toComposition(sectionId)
  }

  function finishDrag() {
    const next = droppedComposition.current
    droppedComposition.current = null
    setDraggingId(null)
    if (next) onCompositionChange(next)
  }

  /** 게시 구역 안의 순서만 지나가는 동안 잡는다 — 아직 구성 밖인 행은 놓을 때 들어온다. */
  function handleDragOverPublishedRow(sectionId: number) {
    if (
      draggingId === null ||
      draggingId === sectionId ||
      !composition.includes(draggingId)
    ) {
      return
    }
    onCompositionChange(
      moveIntoPublished(
        composition,
        draggingId,
        composition.indexOf(sectionId),
      ),
    )
  }

  function rowProps(section: CurationSection, order: number | null) {
    return {
      section,
      order,
      change: rowChangeOf(section.sectionId, currentPublished, composition),
      isSelected: section.sectionId === selectedSectionId,
      isDragging: draggingId === section.sectionId,
      onSelect: () => onSelectSection(section.sectionId),
      onStep: (direction: 'up' | 'down') =>
        onCompositionChange(stepRow(composition, section.sectionId, direction)),
      onDragStart: () => setDraggingId(section.sectionId),
      onDragEnd: finishDrag,
    }
  }

  return (
    <div className="flex flex-col gap-3">
      {showPublished && (
        <ul
          aria-label="게시 구성 순서"
          onDragOver={(event) => event.preventDefault()}
          onDrop={(event) =>
            applyDrop(event, (sectionId) =>
              moveIntoPublished(composition, sectionId, composition.length),
            )
          }
          className="flex min-h-11 flex-col gap-2"
        >
          {publishedRows.map((section) => (
            <SectionRow
              key={section.sectionId}
              {...rowProps(section, composition.indexOf(section.sectionId) + 1)}
              onDragOverRow={() =>
                handleDragOverPublishedRow(section.sectionId)
              }
              onDropRow={(event) =>
                applyDrop(event, (sectionId) =>
                  // 이미 구성에 있던 행은 지나가며 자리를 잡았다 — 그 자리를 그대로 굳힌다.
                  composition.includes(sectionId)
                    ? composition
                    : moveIntoPublished(
                        composition,
                        sectionId,
                        composition.indexOf(section.sectionId),
                      ),
                )
              }
            />
          ))}
        </ul>
      )}

      {showArchived && (
        <div className="flex flex-col gap-2">
          <div className="flex flex-col gap-0.5">
            <p className="text-secondary text-[12px] font-bold">
              보관 큐레이션
            </p>
            <p className="text-secondary text-[11px]">
              {CURATION_MESSAGES.dragHint}
            </p>
          </div>
          <ul
            aria-label="보관 큐레이션"
            onDragOver={(event) => event.preventDefault()}
            onDrop={(event) =>
              applyDrop(event, (sectionId) =>
                moveIntoArchive(composition, sectionId),
              )
            }
            className="flex min-h-11 flex-col gap-2"
          >
            {archivedRows.map((section) => (
              <SectionRow
                key={section.sectionId}
                {...rowProps(section, null)}
                onDragOverRow={() => undefined}
                onDropRow={(event) =>
                  applyDrop(event, (sectionId) =>
                    moveIntoArchive(composition, sectionId),
                  )
                }
              />
            ))}
          </ul>
        </div>
      )}

      <p className="text-secondary text-[11px]">
        {CURATION_MESSAGES.keyboardHint}
      </p>
    </div>
  )
}
