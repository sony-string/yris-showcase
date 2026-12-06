import type { LinkProps } from '@tanstack/react-router'

/**
 * 작품 워크스페이스 탭 목록 정본 (ARCH-FDH-134 LD-2).
 *
 * 순서와 이름은 `PRD-FDH-134 §4`, 경로는 `ARCH-FDH-134 §5` 라우트 표 11행에 FDH-138 「사실 목록」(SD-16 개정) · 「공개 회차」 · 「등장인물」을 더한 14행이다. 탭바와
 * 자리표시자가 **같은 배열**을 읽는 것이 이 모듈의 존재 이유다 — 이름의 원천이 둘로 갈리면
 * 탭에 적힌 글자와 이동한 자리에 적힌 글자가 따로 논다.
 *
 * 하위 FDH-137~146은 이 파일을 고치지 않는다. 자기 라우트 파일의 `Route.component`만
 * 채우면 된다(SD-3).
 *
 * 소유 스토리 열은 담지 않는다 — 문서 정보이고 화면이 쓰지 않는다(FR-9와 같은 규율).
 */
export interface WorkspaceTab {
  readonly label: string
  /** 라우터 경로 리터럴. `LinkProps['to']`라 존재하지 않는 경로를 적으면 컴파일이 깨진다. */
  readonly to: LinkProps['to']
}

export const WORKSPACE_TABS = [
  { label: '작품 개요', to: '/anime/$animeId/overviews' },
  { label: '블록 뷰', to: '/anime/$animeId/blocks/views' },
  { label: '사실 목록', to: '/anime/$animeId/facts' },
  { label: '블록 노출 설정', to: '/anime/$animeId/blocks/settings' },
  { label: '작품 회차 메타', to: '/anime/$animeId/episodes' },
  { label: '글로서리', to: '/anime/$animeId/glossaries' },
  { label: '공개 회차', to: '/anime/$animeId/reveals' },
  { label: '등장인물', to: '/anime/$animeId/characters' },
  { label: '삽입곡 링크', to: '/anime/$animeId/song-links' },
  { label: '자막 매핑', to: '/anime/$animeId/subtitles' },
  { label: '보강 후보', to: '/anime/$animeId/enrichments' },
  { label: '검수 큐 목록', to: '/anime/$animeId/review-required' },
  { label: '활동 기록', to: '/anime/$animeId/activities' },
  { label: '작품 게시', to: '/anime/$animeId/publish' },
] as const satisfies readonly WorkspaceTab[]

/** 위 배열에 실제로 실린 경로만 받는 타입 — 자리표시자가 오탈자로 다른 이름을 쓰지 못한다. */
export type WorkspaceTabPath = (typeof WORKSPACE_TABS)[number]['to']

/**
 * 탭 하나의 이름. 자식 라우트 14개가 자기 자리표시자에 넘길 값을 여기서 받아 간다.
 *
 * 인자 타입이 배열에서 파생돼 없는 경로는 컴파일 단계에서 걸린다. 그럼에도 폴백을 둔 것은
 * 그 불가능한 경우를 대비한 게 아니라 `!` 단언을 쓰지 않기 위해서다(린트 `no-non-null-assertion`).
 */
export function workspaceTabLabel(to: WorkspaceTabPath): string {
  return WORKSPACE_TABS.find((tab) => tab.to === to)?.label ?? to
}
