/**
 * jsdom용 IntersectionObserver 스텁 — 테스트가 교차를 직접 발화한다.
 *
 * jsdom에는 레이아웃이 없어 요소가 화면에 들어왔는지 알 수 없다. 그래서 「지금 감시 요소가 화면
 * 안인가」를 전역 값 하나로 두고, 관찰을 시작하는 순간과 값이 바뀔 때 모든 관찰자에게 그 값을
 * 알린다(실제 IntersectionObserver도 관찰 시작 직후 현재 상태를 한 번 알린다).
 */

let intersecting = false
const observers = new Set<StubIntersectionObserver>()

class StubIntersectionObserver implements IntersectionObserver {
  readonly root = null
  readonly rootMargin: string
  readonly scrollMargin = '0px'
  readonly thresholds = [0]
  private readonly callback: IntersectionObserverCallback
  private readonly targets = new Set<Element>()

  constructor(
    callback: IntersectionObserverCallback,
    options?: IntersectionObserverInit,
  ) {
    this.callback = callback
    this.rootMargin = options?.rootMargin ?? '0px'
  }

  observe(target: Element): void {
    this.targets.add(target)
    observers.add(this)
    queueMicrotask(() => this.notify())
  }

  unobserve(target: Element): void {
    this.targets.delete(target)
  }

  disconnect(): void {
    this.targets.clear()
    observers.delete(this)
  }

  takeRecords(): IntersectionObserverEntry[] {
    return []
  }

  notify(): void {
    if (this.targets.size === 0) return
    const entries = [...this.targets].map(
      (target) =>
        ({
          target,
          isIntersecting: intersecting,
          intersectionRatio: intersecting ? 1 : 0,
        }) as IntersectionObserverEntry,
    )
    this.callback(entries, this)
  }
}

export function installIntersectionObserverStub(): void {
  window.IntersectionObserver = StubIntersectionObserver
}

/** 감시 요소가 화면 안에 있는지를 바꾸고 모든 관찰자에게 알린다. */
export function setIntersecting(value: boolean): void {
  intersecting = value
  for (const observer of observers) observer.notify()
}

/**
 * 감시 요소가 한 번 화면에 들어왔다 나간 것처럼 — 지금 관찰자들에게 교차를 알리고, 그 뒤 새로
 * 시작하는 관찰은 교차하지 않은 상태로 받는다. 페이지가 붙어 감시 요소가 아래로 밀려난 상황이다.
 */
export function triggerIntersectionOnce(): void {
  setIntersecting(true)
  intersecting = false
}

export function resetIntersectionObserverStub(): void {
  intersecting = false
  observers.clear()
}
