import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { OTT_PROVIDERS, type OttProvider } from '@/lib/cowatch-ott'
import { FieldLabel } from './FieldLabel'

interface OttCardsProps {
  /**
   * 링크 있는 회차가 하나라도 있는 OTT — 상세가 아직 없으면(작품 없음·받는 중·실패) null이다. 받은 상세에 없는 OTT
   * 카드만 끄고 「이 작품은 {OTT} 링크가 없어요」를 단다.
   */
  available: readonly OttProvider[] | null
  value: OttProvider | null
  onChange: (value: OttProvider) => void
  /** 카드를 모두 끈다 — 작품 없음·상세 받는 중·실패·흐름 진행 중. */
  isDisabled: boolean
}

/**
 * 볼 OTT — 넷플릭스·TVING·쿠팡플레이 카드 세 장(SPEC-FDH-409-web §3.4, Figma 409.W1, cowatch-extension#66). 방
 * 만들기와 회원 편성하기가 같이 쓴다.
 *
 * 방 종류 카드(`VisibilityCards`)와 같은 테두리·라디오 모양이다 — 칸 이름을 legend로 둔 `fieldset` 안의 네이티브
 * 라디오를 카드로 감싸, 꺼진 카드는 라디오 묶음의 화살표 이동에서 빠진다. 아무 카드도 고르지 않은 상태가 있다(링크
 * 있는 OTT가 둘인 작품을 처음 고른 때). 요소 id·값에는 OTT 코드를 싣지 않는다 — 화면 글자는 표시 이름뿐이다.
 */
export function OttCards({
  available,
  value,
  onChange,
  isDisabled,
}: OttCardsProps) {
  const { t } = useTranslation()
  const name = useId()

  return (
    <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
      <legend className="mb-2 p-0">
        <FieldLabel>{t('cowatch.create.ott.label')}</FieldLabel>
      </legend>
      <div className="flex flex-wrap gap-2">
        {OTT_PROVIDERS.map((provider, index) => {
          const hasNoLinks = available !== null && !available.includes(provider)
          const isCardDisabled = isDisabled || hasNoLinks
          const isChecked = value === provider
          const titleId = `${name}-${index}`
          const hintId = `${name}-${index}-hint`
          return (
            <label
              key={provider}
              className={`flex flex-1 items-start gap-3 rounded-md px-4 py-3.5 wrap-break-word ${
                isChecked ? 'border-accent border-2' : 'border-border border'
              } ${isCardDisabled ? 'cursor-not-allowed opacity-40' : 'cursor-pointer'}`}
            >
              <input
                type="radio"
                name={name}
                aria-labelledby={titleId}
                aria-describedby={hasNoLinks ? hintId : undefined}
                checked={isChecked}
                disabled={isCardDisabled}
                onChange={() => onChange(provider)}
                // 방 종류 카드와 같은 라디오 — 지름 20, 고르면 안쪽 테두리 6 accent에 가운데가 흰 모양.
                className="border-border bg-surface checked:border-accent focus-visible:outline-accent mt-0.5 size-5 shrink-0 appearance-none rounded-full border-2 checked:border-6 focus-visible:outline-2 focus-visible:outline-offset-2"
              />
              <span className="flex flex-col gap-0.5">
                <span id={titleId} className="text-primary text-base font-bold">
                  {t(`cowatch.ott.${provider}`)}
                </span>
                {hasNoLinks && (
                  <span id={hintId} className="text-secondary text-sm">
                    {t('cowatch.create.ott.noLinks', { context: provider })}
                  </span>
                )}
              </span>
            </label>
          )
        })}
      </div>
    </fieldset>
  )
}
