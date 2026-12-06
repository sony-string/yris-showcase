/**
 * NDJSON 응답 본문을 줄 단위 JSON으로 읽는 비동기 생성기 (SPEC-FDH-12-fe-panel §3.2).
 *
 * 한 줄 = JSON 값 하나다. 청크 경계가 줄 가운데(여러 바이트 글자 가운데 포함)에 걸려도 줄이 끝날
 * 때까지 모아 읽는다. JSON이 아닌 줄은 그 줄만 버리고 `onInvalidLine`으로 알린다 — 한 줄 때문에
 * 스트림 전체를 버리지 않는다.
 *
 * 연결이 끊기면 읽기가 던진다. 본문이 끝나면 생성기가 끝난다 — 종료 이벤트를 받았는지는 호출부가 본다.
 *
 * `signal`이 끊기면 읽기를 그 자리에서 멈춘다(본문이 끝난 것처럼 끝난다). 요청의 abort가 이미 받은
 * 응답의 본문까지 끊어 주는지는 환경마다 달라서, 기다리던 읽기를 여기서 직접 놓는다.
 */
export async function* readNdjson(
  response: Response,
  onInvalidLine?: () => void,
  signal?: AbortSignal,
): AsyncGenerator<unknown, void, void> {
  if (response.body === null) return
  const reader = response.body.getReader()
  const stop = () => void reader.cancel().catch(() => {})
  signal?.addEventListener('abort', stop, { once: true })
  const decoder = new TextDecoder()
  let buffer = ''

  function* drain(isLast: boolean): Generator<unknown> {
    const lines = buffer.split('\n')
    buffer = isLast ? '' : (lines.pop() ?? '')
    for (const line of lines) {
      if (line.trim() === '') continue
      try {
        yield JSON.parse(line) as unknown
      } catch {
        onInvalidLine?.()
      }
    }
  }

  try {
    for (;;) {
      const { done, value } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      yield* drain(false)
    }
    buffer += decoder.decode()
    yield* drain(true)
  } finally {
    signal?.removeEventListener('abort', stop)
    // 호출부가 중간에 그만 읽어도 연결을 붙들고 있지 않는다.
    stop()
  }
}
