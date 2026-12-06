import { useId } from 'react'
import { Link } from '@tanstack/react-router'
import { PlotBasisCells } from '@/components/plot-basis/PlotBasisCells'
import {
  CELL_CLASSES,
  cellKind,
  lastOrdinal,
  tailStart,
} from '@/components/plot-basis/plot-basis'
import type { CellKind } from '@/components/plot-basis/plot-basis'
import type { PlotBasis } from '@/schemas/anime'
import type { EpisodeRange } from '@/schemas/job-launch'

/** 줄거리 원천을 못 읽었을 때 다섯째 칸과 상자가 같은 문구를 쓴다. */
export const PLOT_BASIS_LOAD_FAILED = '줄거리 원천을 불러오지 못했습니다'

/** 개수 알약의 이름 — 칸 범례와 달리 «이번 실행에서 무엇으로 만드나»로 읽힌다. */
const COUNT_LABELS: Record<CellKind, string> = {
  wiki: '위키',
  subtitle: '자막',
  designated: '자막 지정',
  auto: '수집 때 자동 판정',
}

const COUNT_ORDER: CellKind[] = ['wiki', 'subtitle', 'designated', 'auto']

// ponytail: 칸은 앞 500화까지만 센다 — 끝 회차는 상한 없는 입력이라 오타 하나(예: 3600000)로 수백만 칸을
// 그릴 수 있다. 한 번에 500화를 넘겨 내는 실행이 생기면 목록 밖 구간을 개수로만 접어 센다.
const MAX_CELLS = 500

interface RangePlotBasisProps {
  animeId: number
  plotBasis: PlotBasis
  progressedThrough: number | null
  /** 직접 지정이고 입력이 성립하면 그 구간. 자동 결정이면 없다. */
  episodeRange: EpisodeRange | undefined
  isManual: boolean
}

/**
 * 회차 범위 아래 줄거리 원천 상자(SPEC-FDH-135-plot-basis-ui §2 잡 실행 카드).
 *
 * 원천은 발주 본문에 실리지 않는다 — 작품 설정의 회차 지정이 그대로 쓰인다. 이 상자는 이번 실행이
 * 어느 회차를 무엇으로 만들지 미리 보이고, 바꾸려면 작품 설정 편집으로 보낸다.
 */
export function RangePlotBasis({
  animeId,
  plotBasis,
  progressedThrough,
  episodeRange,
  isManual,
}: RangePlotBasisProps) {
  const titleId = useId()
  const { episodes, subtitleBasis } = plotBasis
  const last = lastOrdinal(episodes)
  const start = (progressedThrough ?? 0) + 1
  // 직접 지정은 입력 구간, 자동 결정은 진행 다음 회차부터 목록 끝까지다.
  const [from, to] = isManual
    ? episodeRange === undefined
      ? [1, 0]
      : [episodeRange.start, episodeRange.end]
    : [start, last]
  const byOrdinal = new Map(
    episodes.map((episode) => [episode.episodeOrdinal, episode]),
  )
  const length = Math.max(0, to - from + 1)
  const cells = Array.from(
    { length: Math.min(length, MAX_CELLS) },
    (_, index) => {
      const ordinal = from + index
      // 목록에 없는 회차는 아직 수집 전이다 — 지정이 있으면 지정으로 칠한다.
      const episode = byOrdinal.get(ordinal) ?? {
        episodeOrdinal: ordinal,
        state: 'pending' as const,
      }
      return { ordinal, kind: cellKind(episode, subtitleBasis) }
    },
  )
  const counts = COUNT_ORDER.map((kind) => ({
    kind,
    count: cells.filter((cell) => cell.kind === kind).length,
  })).filter((entry) => entry.count > 0)

  return (
    <section
      aria-labelledby={titleId}
      className="border-border flex flex-col gap-2.5 rounded-[8px] border px-4 py-3"
    >
      <div className="flex flex-wrap items-center gap-2">
        <h4 id={titleId} className="text-primary text-[12px] font-bold">
          {isManual
            ? '이번 범위의 줄거리 원천'
            : `이번 실행 예상 회차(${start}화부터)의 줄거리 원천`}
        </h4>
        {counts.map(({ kind, count }) => (
          <span
            key={kind}
            className={`rounded-[3px] px-2 text-[11px] leading-5 ${CELL_CLASSES[kind]}`}
          >
            {`${COUNT_LABELS[kind]} ${count}`}
          </span>
        ))}
        <Link
          to="/anime/manage/$animeId"
          params={{ animeId: String(animeId) }}
          className="text-primary ml-auto text-[11px] underline"
        >
          회차별 설정 ›
        </Link>
      </div>
      {cells.length > 0 && <PlotBasisCells label="회차 칸" cells={cells} />}
      {length > MAX_CELLS && (
        <p className="text-secondary text-[11px]">
          {`앞 ${MAX_CELLS}화만 보입니다`}
        </p>
      )}
      {!isManual && (
        <p className="text-secondary text-[11px]">
          {`${tailStart(last, subtitleBasis.fromOrdinal)}화 이후 ${
            subtitleBasis.fromOrdinal === null ? '자동' : '자막'
          }`}
        </p>
      )}
    </section>
  )
}
