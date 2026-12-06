interface CurationSummaryProps {
  /** 모수 조회가 아직 없거나 실패했으면 null — 그 타일만 값을 비운다. */
  publishedCount: number | null
  archivedCount: number | null
  /** 화면이 들고 있는 값이라 서버 사정과 무관하게 늘 그린다. */
  pendingChangeCount: number
  releaseCount: number | null
}

/** 이력은 서버가 최근 20건까지만 내려 준다 — 20건이면 그 위가 있다는 뜻이다. */
const RELEASE_CAP = 20

function tileValue(count: number | null) {
  return count === null ? '—' : String(count)
}

/** 요약 4수치 — 게시 중·보관은 모수 응답 집계, 보류 변경은 화면 상태, 게시 이력은 이력 응답. */
export function CurationSummary({
  publishedCount,
  archivedCount,
  pendingChangeCount,
  releaseCount,
}: CurationSummaryProps) {
  const tiles = [
    {
      label: '게시 중',
      caption: '메인 노출 섹션',
      value: tileValue(publishedCount),
    },
    {
      label: '보관',
      caption: '메인 미노출 섹션',
      value: tileValue(archivedCount),
    },
    {
      label: '보류 변경',
      caption: '반영 대기',
      value: String(pendingChangeCount),
      isHighlighted: pendingChangeCount > 0,
    },
    {
      label: '게시 이력',
      caption: '반영 기록',
      value:
        releaseCount !== null && releaseCount >= RELEASE_CAP
          ? `${RELEASE_CAP}+`
          : tileValue(releaseCount),
    },
  ]

  return (
    <section aria-label="큐레이션 요약" className="grid grid-cols-4 gap-5">
      {tiles.map((tile) => (
        <div
          key={tile.label}
          role="group"
          aria-label={tile.label}
          className={`flex items-end justify-between gap-3 rounded-lg border px-6 py-5 ${
            tile.isHighlighted
              ? 'border-brand-coral bg-brand-coral-soft'
              : 'border-border bg-surface'
          }`}
        >
          <div className="flex flex-col gap-1">
            <p
              className={`text-[13px] font-bold ${
                tile.isHighlighted ? 'text-brand-coral' : 'text-primary'
              }`}
            >
              {tile.label}
            </p>
            <p className="text-secondary text-[11px]">{tile.caption}</p>
          </div>
          <p
            className={`text-[28px] leading-none font-bold ${
              tile.isHighlighted ? 'text-brand-coral' : 'text-primary'
            }`}
          >
            {tile.value}
          </p>
        </div>
      ))}
    </section>
  )
}
