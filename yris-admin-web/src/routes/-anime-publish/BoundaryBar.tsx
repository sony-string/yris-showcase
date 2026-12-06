import {
  Badge,
  SegmentedControl,
  SegmentedControlItem,
  Selector,
} from '@astryxdesign/core'
import type { PublishAxis, PublishLang } from '@/schemas/publish'
import { PUBLISH_MESSAGES } from './messages'

interface BoundaryBarProps {
  boundary: PublishAxis['boundary']
  episodeVisibility: PublishAxis['episodeVisibility']
  lang: PublishLang | undefined
  onBoundaryChange: (boundary: number) => void
  onLangChange: (lang: PublishLang) => void
}

/**
 * 경계 선택 · 회차 공개 chip · 언어 토글 (FR-3·15·16).
 *
 * **회차 공개 chip이 게시 상태 pill과 다른 자리에 선다**(FR-16 · SC-9) — 상태 pill은 표 안의
 * 게시 축이고 이 chip은 공개 축이다. 합쳐 그리면 「게시 중인데 안 보인다」가 한 값으로 뭉개진다.
 *
 * **언어 토글은 보기 전용이다**(SD-3) — 표·업로드 목록의 모수만 바꾸고 게시 실행 대상은
 * 바꾸지 않는다. 실행은 언제나 ko·en을 함께 올린다.
 */
export function BoundaryBar({
  boundary,
  episodeVisibility,
  lang,
  onBoundaryChange,
  onLangChange,
}: BoundaryBarProps) {
  const max = boundary.max
  // 1화부터 `max`까지 전 회차를 담는다(FR-3 · US-1.2). `max`가 없으면 고를 값을 만들지 않는다.
  const options =
    max === null
      ? []
      : Array.from({ length: max }, (_, index) => ({
          value: String(index + 1),
          label: `${index + 1}화 경계`,
        }))

  return (
    <div className="flex flex-wrap items-center gap-3">
      <Selector
        label={PUBLISH_MESSAGES.boundaryLabel}
        isLabelHidden
        size="sm"
        options={options}
        value={
          boundary.selected === null ? undefined : String(boundary.selected)
        }
        isDisabled={max === null}
        disabledMessage={PUBLISH_MESSAGES.boundaryEmpty}
        onChange={(value) => onBoundaryChange(Number(value))}
      />

      {/* `episodeId`가 없는 경계엔 여닫을 대상이 없다 — chip도 그리지 않는다(§2 회차 7항). */}
      {episodeVisibility !== null && boundary.episodeId !== null && (
        <Badge
          variant={episodeVisibility === 'opened' ? 'green' : 'red'}
          label={
            episodeVisibility === 'opened'
              ? PUBLISH_MESSAGES.visibilityOpened
              : PUBLISH_MESSAGES.visibilityClosed
          }
        />
      )}

      <SegmentedControl
        label={PUBLISH_MESSAGES.langLabel}
        size="sm"
        value={lang ?? 'ko'}
        onChange={(value) => onLangChange(value === 'en' ? 'en' : 'ko')}
      >
        <SegmentedControlItem value="ko" label="KO" />
        <SegmentedControlItem value="en" label="EN" />
      </SegmentedControl>

      <p className="text-secondary text-[12px]">
        {boundary.selected === null
          ? PUBLISH_MESSAGES.boundaryEmpty
          : `${boundary.selected}화까지 본 사용자 기준 · ${lang === 'en' ? '영어' : '한국어'}`}
      </p>
    </div>
  )
}
