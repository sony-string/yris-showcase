import { blockLabel } from '@/lib/block-labels'
import type { PublishAxis } from '@/schemas/publish'
import { PUBLISH_MESSAGES, formatExcludedIsolated } from './messages'

interface UploadTargetListProps {
  pendingItems: PublishAxis['pendingItems']
  excludedIsolated: PublishAxis['excludedIsolated']
}

/**
 * 업로드 대상 + 격리 제외 안내 (FR-5·9).
 *
 * 목록은 **선택 언어**이고 격리 안내는 **양 언어**다 — 그래서 언어를 좁혀 그리지 않는다
 * (§2 표 14항). 좁히면 반대 언어만 격리된 뷰의 제외 사실이 화면에서 사라진다.
 *
 * `viewKey`는 콜론 4튜플을 그대로 그린다 — 화면이 쪼개지 않는다(§5.1 9항).
 */
export function UploadTargetList({
  pendingItems,
  excludedIsolated,
}: UploadTargetListProps) {
  return (
    <section aria-label="업로드 대상" className="flex flex-col gap-3">
      <div>
        <p className="text-secondary text-[10.5px] font-bold tracking-[0.08em]">
          {PUBLISH_MESSAGES.uploadEyebrow}
        </p>
        <h2 className="text-primary text-[17px] font-bold">
          {PUBLISH_MESSAGES.uploadTitle}
        </h2>
        <p className="text-secondary mt-1 text-[12px]">
          {PUBLISH_MESSAGES.uploadDescription}
        </p>
      </div>

      {pendingItems.length === 0 ? (
        <p
          role="status"
          className="text-secondary py-8 text-center text-[13px]"
        >
          {PUBLISH_MESSAGES.uploadEmpty}
        </p>
      ) : (
        <ol className="flex flex-col gap-2">
          {pendingItems.map((item, index) => (
            <li
              key={item.viewKey}
              className="border-border bg-surface flex items-center gap-3 rounded-[10px] border px-3 py-2.5"
            >
              {/* 순번은 흰 카드 위에 서므로 반전 배지다 — 같은 흰색으로 두면 사라진다(시안 146.1A). */}
              <span className="bg-accent text-on-accent flex h-5 w-5 shrink-0 items-center justify-center rounded-[6px] text-[11px] font-bold">
                {index + 1}
              </span>
              <div className="min-w-0 flex-1">
                <p className="text-primary text-[13px] font-bold">
                  {blockLabel(blockTypeOf(item.viewKey))}
                </p>
                <p className="text-secondary truncate text-[11.5px]">
                  {item.viewKey}
                </p>
              </div>
              <span className="text-secondary shrink-0 text-[12px]">
                {`v${item.version}`}
              </span>
            </li>
          ))}
        </ol>
      )}

      {excludedIsolated.count > 0 && (
        <p
          role="status"
          className="bg-brand-coral-tint border-brand-coral-soft text-brand-coral rounded-[10px] border px-3 py-2.5 text-[12px]"
        >
          {formatExcludedIsolated(
            excludedIsolated.count,
            excludedIsolated.reasons,
          )}
        </p>
      )}
    </section>
  )
}

/**
 * 표시용 블록 이름은 `viewKey`의 마지막 조각에서 얻는다.
 *
 * 계약이 업로드 항목에 `blockType`을 따로 싣지 않아 여기 말고는 출처가 없다. 어휘 밖 값이면
 * `blockLabel`이 계약값을 그대로 돌려주므로 화면이 깨지지 않는다.
 */
function blockTypeOf(viewKey: string): string {
  const parts = viewKey.split(':')
  return parts[parts.length - 1] ?? viewKey
}
