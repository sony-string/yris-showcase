import { Link } from '@tanstack/react-router'
import type { CorrectionEnqueueFailure } from './messages'

interface CorrectionFailureNoticeProps {
  animeId: string
  blockType: string
  /** 고른 출처의 접기 키 — 사실 목록이 그 대상을 연다. 없으면 링크를 그리지 않는다. */
  foldKey: string | null
  failure: CorrectionEnqueueFailure
}

/**
 * 값 교정 창 안의 적재 실패 — 창을 닫지 않고 알린다. 원천 사실이 그사이 바뀌었거나 같은 키가
 * 둘이면 고른 출처의 사실 목록으로 잇는다.
 */
export function CorrectionFailureNotice({
  animeId,
  blockType,
  foldKey,
  failure,
}: CorrectionFailureNoticeProps) {
  return (
    <div className="flex flex-col gap-1 px-1">
      <p role="alert" className="text-error text-[12.5px] font-bold">
        {failure.message}
      </p>
      {failure.linksFactList && foldKey !== null && (
        <Link
          to="/anime/$animeId/facts"
          params={{ animeId }}
          search={{ block: blockType, subject: [foldKey] }}
          className="text-brand-coral text-[12.5px] font-bold"
        >
          사실 목록에서 보기
        </Link>
      )}
    </div>
  )
}
