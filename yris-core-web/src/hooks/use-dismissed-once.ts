import { useCallback, useEffect, useState } from 'react'
import { readStored, writeStored } from '@/lib/storage'

/**
 * 한 번 닫으면 이 브라우저에서 다시 띄우지 않는 안내의 닫힘 기록 — 같이보기 편성표 안내(core-web #180)와 회차 선택
 * 창의 「장면으로 찾기」 안내(core-web #244)가 함께 쓴다. 저장 값은 `'done'`이고, 값이 있으면 닫힌 것이다.
 *
 * 닫는 길은 둘이다 — `dismiss()`(닫기 버튼 등)와, 안내가 가리키는 일을 한 번이라도 한 것(`isActedOn`이 참이 된
 * 순간). 후자는 렌더 중에 상태를 맞추고 기록은 효과가 남긴다 — 그 일이 어느 길로 일어났든(버튼 · 주소 · 저장된
 * 복구 정보) 한 자리에서 잡는다.
 */
export function useDismissedOnce(
  key: string,
  isActedOn: boolean,
): { isDone: boolean; dismiss: () => void } {
  const [isDone, setIsDone] = useState(() => readStored(key) !== null)
  if (isActedOn && !isDone) setIsDone(true)

  const dismiss = useCallback(() => {
    writeStored(key, 'done')
    setIsDone(true)
  }, [key])

  useEffect(() => {
    if (isActedOn) writeStored(key, 'done')
  }, [key, isActedOn])

  return { isDone, dismiss }
}
