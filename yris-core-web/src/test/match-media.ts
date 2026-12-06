/**
 * `window.matchMedia` 스텁 — jsdom에 없는데 Astryx `useTheme → useMediaQuery`가 불러 렌더 자체가 막힌다.
 * 기본은 모든 쿼리 미매치(라이트 · 마우스 · 모션 정상)이고, 휴대폰 배치(`(pointer: coarse)`)·기기 다크 같은
 * 분기를 볼 테스트가 `setMatchingMediaQueries`로 맞는 쿼리를 준다. `setup.ts`가 매 테스트 뒤 되돌린다.
 */

let matching = new Set<string>()
/** 쿼리별 `change` 구독자 — 렌더 뒤의 `setMatchingMediaQueries`가 맞음이 바뀐 쿼리에 알린다. */
const changeListeners = new Map<string, Set<EventListener>>()

function listenersOf(query: string): Set<EventListener> {
  let listeners = changeListeners.get(query)
  if (listeners === undefined) {
    listeners = new Set()
    changeListeners.set(query, listeners)
  }
  return listeners
}

/** `view`는 대역을 깔 창 — 채팅 띄우기 테스트의 가짜 창도 같은 값을 준다. */
export function installMatchMediaStub(view: Window = window): void {
  view.matchMedia = (query: string): MediaQueryList =>
    ({
      matches: matching.has(query),
      media: query,
      onchange: null,
      addEventListener: (_type: string, listener: EventListener) => {
        listenersOf(query).add(listener)
      },
      removeEventListener: (_type: string, listener: EventListener) => {
        listenersOf(query).delete(listener)
      },
      addListener: () => {},
      removeListener: () => {},
      dispatchEvent: () => false,
    }) as MediaQueryList
}

/** 이 쿼리들만 맞는다 — 보통 렌더 전에 부른다. 렌더 뒤에 부르면 맞음이 바뀐 쿼리에 `change`를 낸다(`act` 안에서). */
export function setMatchingMediaQueries(queries: readonly string[]): void {
  const previous = matching
  matching = new Set(queries)
  changeListeners.forEach((listeners, query) => {
    if (previous.has(query) === matching.has(query)) return
    const event = new Event('change')
    listeners.forEach((listener) => listener(event))
  })
}

/** 처음(모두 미매치)으로 — 테스트가 `window.matchMedia`를 통째로 갈아 끼웠어도 되돌린다. */
export function resetMatchMediaStub(): void {
  matching = new Set()
  changeListeners.clear()
  installMatchMediaStub()
}
