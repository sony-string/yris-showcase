import type { ReactNode } from 'react'
import type { PlotBasis } from '@/schemas/anime'
import type { RegisteredAnime } from '@/schemas/registered-anime'
import { PLOT_BASIS_LOAD_FAILED } from './RangePlotBasis'

interface RunAnimeCardProps {
  anime: RegisteredAnime
  /** 이 작품의 회차 원천 조회 — 받는 중이면 없다. */
  plotBasis?: PlotBasis
  plotBasisError?: boolean
}

interface CardFieldProps {
  label: string
  /** 표시명만 말줄임한다 — 나머지 자리는 문장이라 잘리면 뜻이 사라진다. */
  isTruncated?: boolean
  children: ReactNode
}

function CardField({ label, isTruncated = false, children }: CardFieldProps) {
  return (
    <div className="flex min-w-0 flex-col gap-1">
      <p className="text-secondary text-[11px]">{label}</p>
      <p
        className={`text-primary text-[13px] font-bold ${
          isTruncated ? 'truncate' : ''
        }`}
      >
        {children}
      </p>
    </div>
  )
}

/**
 * 실행 작품 카드 — 누적 요청과 진행을 나란히 둔다.
 *
 * 두 값이 같으면 이어 붙이면 되는 상태고, 벌어져 있으면 요청한 만큼 나오지 않은 상태다.
 * 그 간극이 곧 "증분을 낼 자리인지, 실패한 잡을 먼저 볼 자리인지"의 신호라 함께 그린다.
 *
 * 다섯째 칸은 이 작품의 줄거리 원천이다(SPEC-FDH-135-plot-basis-ui §2) — 발주 본문에는 실리지 않고
 * 작품 설정이 그대로 쓰인다.
 */
export function RunAnimeCard({
  anime,
  plotBasis,
  plotBasisError = false,
}: RunAnimeCardProps) {
  const requested = anime.requestedRange
    ? `누적 요청 ${anime.requestedRange.start}–${anime.requestedRange.end}화`
    : '요청 이력 없음'
  const progressed =
    anime.progressedThrough != null
      ? `진행 ${anime.progressedThrough}화`
      : '진행 없음 — 성공한 실행이 아직 없습니다'

  return (
    <section
      aria-label="실행 작품 카드"
      className="border-border grid grid-cols-[1.3fr_0.5fr_1.1fr_1.1fr_1.1fr] gap-4 rounded-[12px] border px-5 py-4"
    >
      <CardField label="실행 작품" isTruncated>
        <span title={anime.displayTitle}>{anime.displayTitle}</span>
      </CardField>
      <CardField label="anime_id">{anime.animeId}</CardField>
      <CardField label="누적 요청">{requested}</CardField>
      <CardField label="진행">{progressed}</CardField>
      <CardField label="줄거리 원천">
        {plotBasisError
          ? PLOT_BASIS_LOAD_FAILED
          : plotBasis === undefined
            ? '불러오는 중'
            : plotBasis.useSubtitle
              ? '위키 + 자막 보충'
              : '위키'}
      </CardField>
    </section>
  )
}
