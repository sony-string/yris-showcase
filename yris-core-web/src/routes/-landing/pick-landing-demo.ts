import { useState } from 'react'
import { CHAINSAW_MAN_DEMO } from './demos/chainsaw-man'
import { EDGERUNNERS_DEMO } from './demos/edgerunners'
import { FRIEREN_DEMO } from './demos/frieren'
import { JUJUTSU_KAISEN_DEMO } from './demos/jujutsu-kaisen'
import type { LandingDemo, LandingDemoSlug } from './landing-demo'

/**
 * 랜딩 가이드 데모 작품 고르기 — 디시 출발 갤러리를 보고 처음 온 사람이 아는 작품으로 데모를 보인다.
 *
 * 디시 배너 캠페인(2610-launch) 광고 세션의 출발 갤러리 중 가이드가 있는 작품의 갤러리만 맞춘다 — 엣지러너·
 * 주술회전·체인소맨(사용자 결정 2026-10-25). 나머지(디시 홈 · 만화 갤러리 · 가이드 없는 작품)는 프리렌이다.
 *
 * 순서: 주소의 `?demo=`(운영 확인용) → 리퍼러 갤러리 → 같은 세션에서 앞서 고른 값 → 프리렌. 랜딩을 떠났다
 * 돌아오면 리퍼러가 yris.live로 바뀌므로 리퍼러로 고른 값만 `sessionStorage`에 남긴다.
 */

/** 갤러리 id → 데모. */
export const GALLERY_DEMO: Readonly<Record<string, LandingDemoSlug>> = {
  edgerunners2077: 'edgerunners',
  joosool: 'jujutsu-kaisen',
  chainsaw: 'chainsaw-man',
}

const DEMOS: Readonly<Record<LandingDemoSlug, LandingDemo>> = {
  frieren: FRIEREN_DEMO,
  'chainsaw-man': CHAINSAW_MAN_DEMO,
  'jujutsu-kaisen': JUJUTSU_KAISEN_DEMO,
  edgerunners: EDGERUNNERS_DEMO,
}

/** 챗봇 데모의 작품 고르기 순서 — 랜딩이 고른 작품이 첫 칸, 나머지는 위 순서대로. */
export function demoChoices(picked: LandingDemo): readonly LandingDemo[] {
  return [picked, ...Object.values(DEMOS).filter((demo) => demo !== picked)]
}

const STORAGE_KEY = 'yris.landingDemo'

/**
 * 디시 갤러리 주소에서 갤러리 id — PC는 `?id=`(정식·마이너·미니 모두), 모바일은 경로 두 번째 칸
 * (`m.dcinside.com/board/<id>/…` · `/mini/<id>/…`). 디시가 아니거나 갤러리가 없으면 `null`.
 */
export function galleryIdFromReferrer(referrer: string): string | null {
  let url: URL
  try {
    url = new URL(referrer)
  } catch {
    return null
  }
  if (
    url.hostname !== 'dcinside.com' &&
    !url.hostname.endsWith('.dcinside.com')
  ) {
    return null
  }
  if (url.hostname === 'm.dcinside.com') {
    return url.pathname.split('/')[2] || null
  }
  return url.searchParams.get('id') || null
}

export function isLandingDemoSlug(value: unknown): value is LandingDemoSlug {
  return typeof value === 'string' && Object.hasOwn(DEMOS, value)
}

export function pickLandingDemoSlug({
  referrer,
  demoParam,
  stored,
}: {
  referrer: string
  demoParam: string | null
  stored: string | null
}): LandingDemoSlug {
  if (isLandingDemoSlug(demoParam)) return demoParam
  const gallery = galleryIdFromReferrer(referrer)
  const fromGallery = gallery === null ? undefined : GALLERY_DEMO[gallery]
  if (fromGallery !== undefined) return fromGallery
  if (isLandingDemoSlug(stored)) return stored
  return 'frieren'
}

/**
 * 이 랜딩 열람의 데모 작품 — 마운트 때 한 번 고르고 열람 내내 바꾸지 않는다.
 *
 * @param demoParam 주소의 `?demo=` 값
 */
export function useLandingDemoPick(demoParam: string | undefined): LandingDemo {
  const [demo] = useState(() => {
    const referrer = document.referrer
    const slug = pickLandingDemoSlug({
      referrer,
      demoParam: demoParam ?? null,
      stored: readStored(),
    })
    const gallery = galleryIdFromReferrer(referrer)
    if (gallery !== null && GALLERY_DEMO[gallery] === slug) writeStored(slug)
    return DEMOS[slug]
  })
  return demo
}

// 저장소는 막혀 있거나(사생활 보호 창 · 사이트 데이터 차단) 비어 있을 수 있다 — 실패하면 없는 셈 친다.
function readStored(): string | null {
  try {
    return window.sessionStorage.getItem(STORAGE_KEY)
  } catch {
    return null
  }
}

function writeStored(slug: LandingDemoSlug): void {
  try {
    window.sessionStorage.setItem(STORAGE_KEY, slug)
  } catch {
    // 기억 못 해도 이번 열람은 고른 데모로 선다.
  }
}
