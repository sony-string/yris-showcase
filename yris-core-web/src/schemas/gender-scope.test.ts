import { describe, expect, it } from 'vitest'

/**
 * 성별 사용 범위 — SPEC-FDH-128-fe §4 케이스 48 (→NFR-3).
 *
 * 성별을 추천·편성에 쓰지 않는다는 것은 코드에서 **참조 지점이 몇 곳인가**로만 고정된다.
 * 서버 쪽 같은 규칙은 ArchUnit이 지킨다(api SPEC 케이스 39) — 이 테스트가 그 화면 짝이다.
 *
 * 값이 아니라 **타입 식별자 `Gender`**를 센다. 목록 상수 `GENDERS`는 선택지를 그리는 데 쓰여
 * 화면 파일에 자연히 나타나므로 경계 신호가 되지 못한다(`\bGender\b`는 `GENDERS`에 걸리지 않는다).
 *
 * 소스는 `node:fs`가 아니라 **Vite의 `import.meta.glob`**으로 읽는다 — 앱 tsconfig에 node 타입이
 * 없어 `fs`를 쓰면 typecheck 게이트가 깨진다.
 */

const sources = import.meta.glob<string>('/src/**/*.{ts,tsx}', {
  query: '?raw',
  import: 'default',
  eager: true,
})

/**
 * 참조가 허용된 파일 — 퍼널·프로필 폼·스키마뿐이다(§2 성별 사용 범위).
 *
 * 여기 없는 파일에서 `Gender`가 보이면 성별이 새로운 화면·저장소로 번진 것이고, 그때는 목록을
 * 늘리기 전에 **그 사용이 NFR-3을 깨지 않는지**부터 본다.
 */
const ALLOWED_FILES = [
  'schemas/user-profile.ts',
  'stores/signup-funnel-store.ts',
  'hooks/use-signup-funnel.ts',
  'components/SignupFunnelModal.tsx',
  'components/ProfileForm.tsx',
]

/** 참조가 0건이면 이 테스트가 공허해진다 — 계약이 살아 있음을 보이는 최소 기준점이다. */
const REQUIRED_REFERENCES = [
  'schemas/user-profile.ts',
  'stores/signup-funnel-store.ts',
]

/** 테스트와 자동 생성 라우트 트리는 화면 코드가 아니다. */
function isProductionSource(path: string): boolean {
  return !/\.test\.tsx?$/.test(path) && !path.endsWith('/routeTree.gen.ts')
}

describe('Gender 참조 범위', () => {
  it('성별 타입을 참조하는 파일은 퍼널·프로필 폼·스키마뿐이다', () => {
    const referencing = Object.entries(sources)
      .filter(([path, source]) => {
        return isProductionSource(path) && /\bGender\b/.test(source)
      })
      .map(([path]) => path.replace('/src/', ''))
      .sort()

    // 허용 밖 파일이 하나라도 있으면 성별이 새 화면·저장소로 번진 것이다.
    expect(
      referencing.filter((path) => !ALLOWED_FILES.includes(path)),
    ).toStrictEqual([])
    expect(referencing).toEqual(expect.arrayContaining(REQUIRED_REFERENCES))
  })
})
