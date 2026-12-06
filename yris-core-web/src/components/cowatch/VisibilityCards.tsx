import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import type { RoomVisibility } from '@/hooks/use-create-room-form'
import { FieldLabel } from './FieldLabel'

interface VisibilityCardsProps {
  value: RoomVisibility
  onChange: (value: RoomVisibility) => void
  isDisabled: boolean
}

const OPTIONS = [
  { value: 'PUBLIC', key: 'public' },
  { value: 'PRIVATE', key: 'private' },
] as const

/**
 * 방 종류 — 공개·비번방 카드 두 개(제목과 한 줄 설명, 고른 카드는 굵은 테두리).
 *
 * Astryx `RadioList`는 항목이 카드 모양(테두리·고른 카드 강조)으로 그려지지 않아, 칸 라벨을 legend로 둔
 * `fieldset` 안의 네이티브 라디오를 카드로 감싼다. 키보드 조작은 라디오 묶음 그대로다.
 *
 * 두 카드는 한 줄에 나란히 놓되, 카드 글씨의 가장 긴 낱말이 들어가지 않을 만큼 좁아지면(320 폭 등)
 * 위아래로 쌓는다. 같이보기 범위가 물려주는 overflow-wrap:anywhere는 카드의 최소 폭을 한 글자로
 * 낮춰 카드가 낱말보다 좁게 줄어들므로, 카드에서는 break-word로 덮어 최소 폭을 낱말 폭으로 돌린다.
 */
export function VisibilityCards({
  value,
  onChange,
  isDisabled,
}: VisibilityCardsProps) {
  const { t } = useTranslation()
  const name = useId()

  return (
    <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
      <legend className="mb-2 p-0">
        <FieldLabel>{t('cowatch.create.visibility.label')}</FieldLabel>
      </legend>
      <div className="flex flex-wrap gap-2">
        {OPTIONS.map((option) => {
          const isChecked = value === option.value
          return (
            <label
              key={option.value}
              className={`flex flex-1 cursor-pointer items-start gap-3 rounded-md px-4 py-3.5 wrap-break-word ${
                isChecked ? 'border-accent border-2' : 'border-border border'
              } ${isDisabled ? 'cursor-not-allowed opacity-40' : ''}`}
            >
              <input
                type="radio"
                name={name}
                aria-labelledby={`${name}-${option.key}`}
                aria-describedby={`${name}-${option.key}-hint`}
                value={option.value}
                checked={isChecked}
                disabled={isDisabled}
                onChange={() => onChange(option.value)}
                // 시안 라디오는 지름 20 — 빈 칸은 옅은 테두리, 고르면 안쪽 테두리 6 accent에 가운데가 흰
                // 모양이다. 네이티브 라디오 모양으로는 나오지 않아 모양만 지우고 테두리로 그린다.
                className="border-border bg-surface checked:border-accent focus-visible:outline-accent mt-0.5 size-5 shrink-0 appearance-none rounded-full border-2 checked:border-6 focus-visible:outline-2 focus-visible:outline-offset-2"
              />
              <span className="flex flex-col gap-0.5">
                <span
                  id={`${name}-${option.key}`}
                  className="text-primary text-base font-bold"
                >
                  {t(`cowatch.create.visibility.${option.key}`)}
                </span>
                <span
                  id={`${name}-${option.key}-hint`}
                  className="text-secondary text-sm"
                >
                  {t(`cowatch.create.visibility.${option.key}Hint`)}
                </span>
              </span>
            </label>
          )
        })}
      </div>
    </fieldset>
  )
}
