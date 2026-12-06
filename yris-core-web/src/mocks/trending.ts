import { http, HttpResponse } from 'msw'
import { SUPPORTED_LANGUAGES, type Language } from '@/lib/i18n'

/**
 * 지금 많이 보는 가이드 목 (SPEC-FDH-401 §4) — 1~10위 한 벌. 변화 표시 다섯 가지(▲·▼·NEW·–·없음)가 다 보이고,
 * 가이드 목 작품(장송의 프리렌)이 7위라 가이드 페이지에서 「보는 중」 줄이 보인다. 둘째 줄은 접힌 메인에서 말줄임이
 * 보이게 긴 제목이다.
 */

type Trend =
  { kind: 'UP' | 'DOWN'; delta: number } | { kind: 'SAME' | 'NEW' } | null

const COVERS = [
  '/covers/101.svg',
  '/covers/102.svg',
  '/covers/201.svg',
  '/covers/301.svg',
]

const ITEMS: {
  animeId: number
  title: Record<Language, string>
  trend: Trend
}[] = [
  {
    animeId: 12,
    title: { ko: '주술회전', en: 'Jujutsu Kaisen' },
    trend: { kind: 'UP', delta: 2 },
  },
  {
    animeId: 13,
    title: { ko: '체인소 맨', en: 'Chainsaw Man' },
    trend: { kind: 'UP', delta: 1 },
  },
  {
    animeId: 14,
    title: {
      ko: '무직전생 ~이세계에 갔으면 최선을 다한다~',
      en: 'Mushoku Tensei: Jobless Reincarnation',
    },
    trend: { kind: 'DOWN', delta: 2 },
  },
  {
    animeId: 31,
    title: { ko: '황천의 츠가이', en: 'Tsugai of Hell' },
    trend: { kind: 'NEW' },
  },
  {
    animeId: 1,
    title: { ko: '강철의 연금술사', en: 'Fullmetal Alchemist' },
    trend: { kind: 'SAME' },
  },
  {
    animeId: 2,
    title: { ko: '진격의 거인', en: 'Attack on Titan' },
    trend: { kind: 'UP', delta: 3 },
  },
  // 가이드 목 작품(`handlers.ts`의 guideAnime) — 그 파일이 이 목을 불러 들여 값을 옮겨 적는다.
  {
    animeId: 501,
    title: { ko: '장송의 프리렌', en: "Frieren: Beyond Journey's End" },
    trend: { kind: 'DOWN', delta: 1 },
  },
  {
    animeId: 15,
    title: { ko: '죠죠의 기묘한 모험 스틸 볼 런', en: 'Steel Ball Run' },
    trend: { kind: 'UP', delta: 1 },
  },
  {
    animeId: 16,
    title: { ko: '나 혼자만 레벨업', en: 'Solo Leveling' },
    trend: { kind: 'SAME' },
  },
  { animeId: 17, title: { ko: '최애의 아이', en: 'Oshi no Ko' }, trend: null },
]

export const trendingHandlers = [
  http.get('*/v1/anime/trending', ({ request }) => {
    const value = new URL(request.url).searchParams.get('lang')
    const language = SUPPORTED_LANGUAGES.find((lang) => lang === value)
    if (language === undefined) {
      return HttpResponse.json(
        { type: 'about:blank', title: 'Invalid lang', status: 400 },
        { status: 400 },
      )
    }
    return HttpResponse.json(
      {
        takenAt: '2026-10-29T05:35:00Z',
        items: ITEMS.map((item, index) => ({
          rank: index + 1,
          animeId: item.animeId,
          title: item.title[language],
          coverUrl: COVERS[index % COVERS.length],
          trend: item.trend,
        })),
      },
      { headers: { 'Cache-Control': 'public, max-age=60' } },
    )
  }),
]
