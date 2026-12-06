import { Link } from '@tanstack/react-router'
import { Badge } from '@astryxdesign/core/Badge'
import { formatTimestamp } from '@/lib/format-timestamp'
import type {
  CommandDigestFailure,
  CommandSourceFact,
} from '@/schemas/pending-command'
import { describeDigestFailure } from './command-row-labels'

interface CommandRowMetaProps {
  animeId: string
  /** 행 이름표 — 「사실 보기」 링크 이름에 붙여 행마다 고유하게 한다. */
  label: string
  actorName: string | null
  sourceFact: CommandSourceFact | null
  digestFailure: CommandDigestFailure | null
}

/**
 * 대기 명령 행의 보조 표시 — 행위자, 소화 실패(사유·시각), 원천 사실 명령이면 그 사실 목록으로
 * 가는 「사실 보기」. 개요의 미소화 명령 카드와 블록 뷰의 이 뷰 명령 카드가 같이 쓴다.
 * 세 칸이 없는 옛 응답에서는 아무것도 그리지 않는다.
 */
export function CommandRowMeta({
  animeId,
  label,
  actorName,
  sourceFact,
  digestFailure,
}: CommandRowMetaProps) {
  return (
    <>
      {actorName && (
        <span className="text-secondary shrink-0 text-[12.5px]">
          · {actorName}
        </span>
      )}
      {digestFailure && (
        <span className="flex shrink-0 items-center gap-1.5 text-[12.5px]">
          <Badge variant="error" label="소화 실패" />
          <span className="text-error">
            {describeDigestFailure(digestFailure.kind)}
            {digestFailure.failedAt &&
              ` · ${formatTimestamp(digestFailure.failedAt)}`}
          </span>
        </span>
      )}
      {sourceFact && (
        // 사실 목록은 저장 키로도 대표 키로도 대상을 고른다 — 명령의 접기 키가 저장 키여도 된다.
        <Link
          to="/anime/$animeId/facts"
          params={{ animeId }}
          search={{
            block: sourceFact.blockType,
            subject: [sourceFact.foldKey],
            episode: sourceFact.episodeOrdinal ?? undefined,
          }}
          aria-label={`${label} — 사실 보기`}
          className="text-brand-coral shrink-0 text-[12.5px] font-bold"
        >
          사실 보기
        </Link>
      )}
    </>
  )
}
