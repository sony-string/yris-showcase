import { RadioList, RadioListItem } from '@astryxdesign/core'
import type { CardSource } from '@/schemas/review'
import { REVIEW_MESSAGES } from './messages'
import { RADIO_HIT_AREA_CLASS } from '@/components/radio-hit-area'

interface SourceEpisodePickerProps {
  sources: CardSource[]
  value: number
  onChange: (index: number) => void
}

/** 회차 사실 문단 미리보기 — 고칠 필드 값들을 한 줄로 잇는다. 목록·객체 값은 JSON으로 적는다. */
function previewOf(fields: Record<string, unknown>) {
  return Object.values(fields)
    .map((value) => (typeof value === 'string' ? value : JSON.stringify(value)))
    .join(' / ')
}

/**
 * 원천 사실 고치기에서 고칠 회차 사실 고르기.
 *
 * 누적 블록의 카드는 처음 나온 회차 사실과 이후 회차 증분 사실을 합친 것이다. 합친 문장을 한
 * 사실에 넣으면 다음 잡에서 문장이 겹치므로, 회차별 문단을 보여 주고 틀린 문단 하나를 고르게 한다.
 * 사실이 하나뿐이면 고를 것이 없어 회차만 밝힌다.
 */
export function SourceEpisodePicker({
  sources,
  value,
  onChange,
}: SourceEpisodePickerProps) {
  if (sources.length === 1) {
    return (
      <p className="text-secondary text-[12px]">
        고칠 회차 사실 · {sources[0].episodeOrdinal}화
      </p>
    )
  }

  return (
    <div className="flex flex-col gap-2">
      <RadioList
        label="고칠 회차 사실"
        value={String(value)}
        onChange={(next) => onChange(Number(next))}
      >
        {sources.map((source, index) => (
          <RadioListItem
            key={`${source.episodeOrdinal}-${source.factPath}`}
            value={String(index)}
            label={`${source.episodeOrdinal}화`}
            description={previewOf(source.fields)}
            className={RADIO_HIT_AREA_CLASS}
          />
        ))}
      </RadioList>
      <p className="bg-muted text-secondary rounded-[8px] px-3 py-2 text-[12px]">
        {REVIEW_MESSAGES.correctionEarlierEpisode}
      </p>
    </div>
  )
}
