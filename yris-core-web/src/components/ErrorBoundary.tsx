import { Component } from 'react'
import type { ReactNode } from 'react'

/**
 * 컴포넌트-스코프 에러 경계 (SPEC-FDH-26-curation §3 FE 에러 상태).
 *
 * **클래스인 이유**: 렌더 예외를 잡는 훅이 React에 없다. 이 레포의 "컴포넌트는 함수 선언식" 규약의
 * 유일한 예외이고, 그래서 잡는 일만 하고 문구·레이아웃은 `fallback`에 위임한다.
 *
 * **라우트 `errorComponent`가 아니라 이 경계를 쓰는 이유**: 라우터가 잡으면 root의 component 전체가
 * 에러 화면으로 교체돼 셸(헤더·네비·푸터)까지 사라진다. 부분 실패를 격리하려면 경계가 셸 안쪽,
 * 실패 단위 바로 바깥에 있어야 한다.
 *
 * 감싼 트리를 **다시 마운트**하는 것이 복구 수단이다 — `onReset`이 실패한 쿼리를 초기화하고
 * (`QueryErrorResetBoundary`), 그 다음 경계가 풀리며 `useSuspenseQuery`가 다시 발사된다. 순서가
 * 반대면 초기화 전 트리가 살아나 같은 에러를 즉시 다시 던진다.
 */

interface ErrorBoundaryProps {
  children: ReactNode
  /** 잡았을 때 그릴 것. 넘겨받은 `retry`를 부르면 경계가 풀린다. */
  fallback: (retry: () => void) => ReactNode
  /** 경계를 풀기 **직전**에 부른다 — 실패한 쿼리를 초기화하는 자리. */
  onReset?: () => void
}

interface ErrorBoundaryState {
  hasError: boolean
}

export class ErrorBoundary extends Component<
  ErrorBoundaryProps,
  ErrorBoundaryState
> {
  state: ErrorBoundaryState = { hasError: false }

  static getDerivedStateFromError(): ErrorBoundaryState {
    return { hasError: true }
  }

  private readonly handleRetry = () => {
    this.props.onReset?.()
    this.setState({ hasError: false })
  }

  render() {
    if (this.state.hasError) {
      return this.props.fallback(this.handleRetry)
    }
    return this.props.children
  }
}
