import { PROVIDERS, providerLabel } from '@/lib/cowatch-links'
import type { Provider } from '@/lib/cowatch-links'
import { OTT_LABEL } from './ott'

/**
 * OTT 칸 [넷플릭스 | TVING | 쿠팡플레이] (SPEC-FDH-409-admin §3.11 「편성·봇 창」, 시안 A5a~A5c,
 * cowatch-extension#66).
 *
 * 편성 넣기·봇 설정이 함께 쓴다. 고른 칸은 진한 바탕이고, 이미 고른 칸을 다시 누르면 아무
 * 일도 없다. 봇 설정도 TVING을 고를 수 있다(「준비 중」 없음, SD-22).
 */
export function OttToggle({
  value,
  onChange,
  disabled = false,
}: {
  value: Provider
  onChange: (provider: Provider) => void
  disabled?: boolean
}) {
  return (
    <div className="flex flex-col gap-1.5">
      <p aria-hidden className="text-primary text-[11px] font-bold">
        {OTT_LABEL}
      </p>
      <div
        role="group"
        aria-label={OTT_LABEL}
        className="border-border bg-surface inline-flex w-fit gap-0.5 rounded-[10px] border p-[3px]"
      >
        {PROVIDERS.map((provider) => {
          const isSelected = provider === value
          return (
            <button
              key={provider}
              type="button"
              aria-pressed={isSelected}
              disabled={disabled}
              onClick={() => {
                if (!isSelected) onChange(provider)
              }}
              className={`min-w-[72px] rounded-[8px] px-4 py-[7px] text-[12px] font-bold whitespace-nowrap disabled:cursor-not-allowed disabled:opacity-50 ${
                isSelected ? 'bg-accent text-on-accent' : 'text-secondary'
              }`}
            >
              {providerLabel(provider)}
            </button>
          )
        })}
      </div>
    </div>
  )
}
