import { Button } from '@astryxdesign/core'

interface AreaErrorProps {
  /**
   * 오류가 난 영역 이름. 재시도 버튼의 접근 가능 이름에 붙는다 — 두 영역이 동시에 실패해도
   * 화면에 같은 이름의 버튼이 둘 생기지 않는다.
   */
  area: string
  /** 실패 문면. 생략하면 공용 「불러오지 못했습니다」다 — 슬러그별 문면을 가진 영역만 준다. */
  message?: string
  /**
   * 재시도 수단. 생략하면 버튼을 그리지 않는다 — 다시 불러도 같은 답이 오는 실패(잘못된 조건·
   * 없는 작품)에 재시도 버튼은 거짓 약속이다(SPEC-FDH-144-commands §3).
   */
  onRetry?: () => void
}

/** 영역 단위 조회 실패 표시. 다른 영역은 이 표시와 무관하게 계속 동작한다. */
export function AreaError({
  area,
  message = '불러오지 못했습니다',
  onRetry,
}: AreaErrorProps) {
  return (
    <div className="flex flex-col items-center gap-4 py-16">
      <p className="text-secondary text-[13px]">{message}</p>
      {onRetry && (
        <Button
          variant="secondary"
          size="sm"
          label="다시 시도"
          aria-label={`${area} 다시 시도`}
          onClick={onRetry}
        />
      )}
    </div>
  )
}
