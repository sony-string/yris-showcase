import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import { BANNER_DEVICES, BANNER_LANGS } from '@/schemas/main-banners'
import type {
  BannerDevice,
  BannerLang,
  BannerStatus,
  BannerText,
  MainBanner,
} from '@/schemas/main-banners'

/**
 * 메인 공지 배너 목 — SPEC-FDH-391 §4 admin-api 계약을 흉내 낸다(배너 CRUD · 사진 · 칸 · 스위치),
 * 순서 설정 미리보기가 읽는 cowatch-api 로비 조회(1위 방)도 여기 둔다.
 *
 * 상태는 서버처럼 저장하지 않고 조회 때 지금 시각으로 계산한다. 처음 데이터는 시안 목록 화면의 여섯 줄이다.
 * 스위치는 첫 배포처럼 켜진 채 시작한다(SD-5).
 */

interface StoredBanner {
  id: number
  kind: 'COWATCH_TOP' | 'IMAGE'
  pcImageAssetKey: string | null
  mobileImageAssetKey: string | null
  linkUrl: string | null
  text: Record<BannerLang, BannerText>
  startsAt: string
  endsAt: string | null
  createdAt: string
}

interface Placement {
  lang: BannerLang
  device: BannerDevice
  bannerId: number
  position: number
}

const ASSET_BASE = 'https://asset.yris.live/'

/** 목 사진 — 그라디언트 SVG(PC 5:2 · 모바일 4:3). 실서버 사진 대신 화면 모양을 보려는 자리라 색만 다르게 둔다. */
function mockImage(from: string, to: string, device: BannerDevice = 'pc') {
  const [width, height] = device === 'pc' ? [1860, 744] : [1200, 900]
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}"><defs><linearGradient id="g" x2="1" y2="1"><stop offset="0" stop-color="${from}"/><stop offset="1" stop-color="${to}"/></linearGradient></defs><rect width="100%" height="100%" fill="url(#g)"/></svg>`
  return `data:image/svg+xml,${encodeURIComponent(svg)}`
}

const MOCK_COLORS: Record<string, [string, string]> = {
  edgerunner: ['#f7e51d', '#d1166a'],
  halloween: ['#ff7e00', '#3d0c45'],
  schedule: ['#3a7bd5', '#00d2ff'],
  frieren: ['#cfd9df', '#5b86e5'],
  spyfamily: ['#f7971e', '#ffd200'],
}

/** `main-banner/<이름>/pc`·`…/mobile` — 이름마다 색, 기기마다 비율. */
const MOCK_IMAGES: Record<string, string> = Object.fromEntries(
  Object.entries(MOCK_COLORS).flatMap(([name, [from, to]]) =>
    BANNER_DEVICES.map((device) => [
      `main-banner/${name}/${device}`,
      mockImage(from, to, device),
    ]),
  ),
)

const UPLOADED_IMAGE = mockImage('#8e2de2', '#4a00e0')

function imageUrlOf(key: string | null) {
  if (key === null) return null
  return (
    MOCK_IMAGES[key] ??
    (key.startsWith('main-banner/upload-')
      ? UPLOADED_IMAGE
      : `${ASSET_BASE}${key}`)
  )
}

/** 목 시각은 «지금»을 기준으로 잡는다 — 날이 지나도 시작 예정·종료됨이 그대로 보이게. */
const DAY = 24 * 60 * 60 * 1000
function daysFromNow(days: number) {
  const hour = 60 * 60 * 1000
  return new Date(
    Math.floor((Date.now() + days * DAY) / hour) * hour,
  ).toISOString()
}

const NO_TEXT: BannerText = { title: null, description: null, ctaLabel: null }

const images = (name: string) => ({
  pcImageAssetKey: `main-banner/${name}/pc`,
  mobileImageAssetKey: `main-banner/${name}/mobile`,
})

function initialBanners(): StoredBanner[] {
  const base = {
    pcImageAssetKey: null,
    mobileImageAssetKey: null,
    linkUrl: null,
    text: { ko: NO_TEXT, en: NO_TEXT },
    endsAt: null,
  }
  return [
    {
      ...base,
      id: 1,
      kind: 'COWATCH_TOP',
      startsAt: '2000-01-01T00:00:00Z',
      createdAt: '2026-10-28T00:00:00Z',
    },
    {
      ...base,
      ...images('edgerunner'),
      id: 2,
      kind: 'IMAGE',
      linkUrl: 'https://yris.live/event/edgerunner',
      text: {
        ko: {
          title: '나와 닮은 엣지러너는?',
          description:
            '12문항으로 알아보는 내 애니 성향 — 결과를 친구에게 공유해 보세요',
          ctaLabel: '테스트 하러 가기',
        },
        en: {
          title: 'Which Edgerunner are you?',
          description: '12 questions to find your anime persona',
          ctaLabel: 'Take the test',
        },
      },
      startsAt: daysFromNow(-1),
      createdAt: '2026-10-28T05:00:00Z',
    },
    {
      ...base,
      ...images('halloween'),
      id: 3,
      kind: 'IMAGE',
      linkUrl: '/cowatch?event=halloween',
      text: {
        ko: NO_TEXT,
        en: {
          title: 'Halloween watch party',
          description: null,
          ctaLabel: 'Join',
        },
      },
      startsAt: daysFromNow(-1),
      createdAt: '2026-10-28T05:10:00Z',
    },
    {
      ...base,
      ...images('schedule'),
      id: 4,
      kind: 'IMAGE',
      linkUrl: '/cowatch?schedule=open',
      text: {
        ko: {
          title: '같이보기 편성표가 열렸어요',
          description: null,
          ctaLabel: '편성표 보기',
        },
        en: NO_TEXT,
      },
      startsAt: daysFromNow(4),
      createdAt: '2026-10-28T06:00:00Z',
    },
    {
      ...base,
      ...images('frieren'),
      id: 5,
      kind: 'IMAGE',
      linkUrl: '/anime/1/guide',
      text: {
        ko: {
          title: '장송의 프리렌 2기 가이드 공개',
          description: null,
          ctaLabel: '가이드 보기',
        },
        en: NO_TEXT,
      },
      startsAt: daysFromNow(-2),
      endsAt: daysFromNow(6),
      createdAt: '2026-10-26T00:00:00Z',
    },
    {
      ...base,
      ...images('spyfamily'),
      id: 6,
      kind: 'IMAGE',
      linkUrl: '/cowatch?cowatchTitleId=4',
      text: {
        ko: {
          title: '스파이 패밀리 같이보기 주간',
          description: null,
          ctaLabel: null,
        },
        en: NO_TEXT,
      },
      startsAt: daysFromNow(-14),
      endsAt: daysFromNow(-4),
      createdAt: '2026-10-14T00:00:00Z',
    },
  ]
}

function initialPlacements(): Placement[] {
  const rows: [BannerLang, BannerDevice, number[]][] = [
    ['ko', 'pc', [1, 2, 4, 5]],
    ['ko', 'mobile', [4, 2, 1]],
    ['en', 'pc', [1, 2, 3]],
    ['en', 'mobile', [3, 2, 1, 5]],
  ]
  return rows.flatMap(([lang, device, ids]) =>
    ids.map((bannerId, index) => ({
      lang,
      device,
      bannerId,
      position: index + 1,
    })),
  )
}

let banners = initialBanners()
let placements = initialPlacements()
let spotlightOn = true
let nextId = 100
/** 1위 방 목 — `null`이면 열린 공개방이 없다. */
let topRoom: Record<string, unknown> | null = null

const DEFAULT_TOP_ROOM = {
  roomId: 'room-1',
  title: '엣지러너 처음부터 정주행 (아마)',
  status: 'OPEN',
  visibility: 'PUBLIC',
  viewerCount: 23,
  anime: {
    cowatchTitleId: 7,
    animeId: 12,
    title: { ko: '사이버펑크: 엣지러너', en: 'Cyberpunk: Edgerunners' },
    coverAssetUrl: mockImage('#0f2027', '#2c5364'),
    bannerAssetUrl: mockImage('#141e30', '#e94057'),
  },
}

export function resetMainBannerMocks(options: { topRoom?: boolean } = {}) {
  banners = initialBanners()
  placements = initialPlacements()
  spotlightOn = true
  nextId = 100
  topRoom = options.topRoom === false ? null : DEFAULT_TOP_ROOM
}
resetMainBannerMocks()

/**
 * 지금 목에 있는 배너의 종류 — 없으면 `undefined`. 이벤트 목록 목(`event-list-handlers.ts`)이 「없는 배너」·
 * 「사진 배너가 아님」을 가르고, 지운 배너의 카드를 걸러(DB CASCADE) 쓴다.
 */
export function mockBannerKindOf(id: number): StoredBanner['kind'] | undefined {
  return banners.find((b) => b.id === id)?.kind
}

function statusOf(banner: StoredBanner, now = Date.now()): BannerStatus {
  if (banner.kind === 'COWATCH_TOP') return 'ALWAYS'
  if (now < Date.parse(banner.startsAt)) return 'SCHEDULED'
  if (banner.endsAt !== null && Date.parse(banner.endsAt) <= now) return 'ENDED'
  return 'LIVE'
}

function view(banner: StoredBanner): MainBanner {
  return {
    id: banner.id,
    kind: banner.kind,
    status: statusOf(banner),
    pcImageAssetKey: banner.pcImageAssetKey,
    pcImageUrl: imageUrlOf(banner.pcImageAssetKey),
    mobileImageAssetKey: banner.mobileImageAssetKey,
    mobileImageUrl: imageUrlOf(banner.mobileImageAssetKey),
    linkUrl: banner.linkUrl,
    text: banner.text,
    startsAt: banner.startsAt,
    endsAt: banner.endsAt,
    placements: placements
      .filter((placement) => placement.bannerId === banner.id)
      .map(({ lang, device, position }) => ({ lang, device, position })),
  }
}

function problem(status: number, type: string, detail: string) {
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

const isLang = (value: unknown): value is BannerLang =>
  BANNER_LANGS.includes(value as BannerLang)
const isDevice = (value: unknown): value is BannerDevice =>
  BANNER_DEVICES.includes(value as BannerDevice)

const blankToNull = (value: unknown) =>
  typeof value === 'string' && value.trim() !== '' ? value.trim() : null

const TEXT_LIMITS: [keyof BannerText, number][] = [
  ['title', 40],
  ['description', 80],
  ['ctaLabel', 20],
]

/** 본문의 `text` — 빠진 언어·칸은 문구 없음이다. */
function textOf(body: Record<string, unknown>): Record<BannerLang, BannerText> {
  const text = (body.text ?? {}) as Record<string, Record<string, unknown>>
  const one = (lang: BannerLang): BannerText => ({
    title: blankToNull(text[lang]?.title),
    description: blankToNull(text[lang]?.description),
    ctaLabel: blankToNull(text[lang]?.ctaLabel),
  })
  return { ko: one('ko'), en: one('en') }
}

/** §4 검증 — 어긋나면 그 필드 이름을 돌려준다. */
function invalidField(
  body: Record<string, unknown>,
  isCreate: boolean,
): string | null {
  for (const field of ['pcImageAssetKey', 'mobileImageAssetKey']) {
    const key = body[field]
    if (isCreate || key !== undefined) {
      if (typeof key !== 'string' || !key.startsWith('main-banner/'))
        return field
    }
  }
  const link = body.linkUrl
  if (
    typeof link !== 'string' ||
    link.length > 2048 ||
    !(link.startsWith('https://') || link.startsWith('/'))
  ) {
    return 'linkUrl'
  }
  const text = textOf(body)
  for (const lang of BANNER_LANGS) {
    for (const [field, limit] of TEXT_LIMITS) {
      if ((text[lang][field]?.length ?? 0) > limit)
        return `text.${lang}.${field}`
    }
  }
  const startsAt =
    typeof body.startsAt === 'string' ? Date.parse(body.startsAt) : Date.now()
  if (typeof body.endsAt === 'string' && Date.parse(body.endsAt) <= startsAt)
    return 'endsAt'
  const slots = body.addToSlots
  if (
    !Array.isArray(slots) ||
    !slots.every(
      (slot: { lang?: unknown; device?: unknown }) =>
        isLang(slot.lang) && isDevice(slot.device),
    )
  ) {
    return 'addToSlots'
  }
  return null
}

function addToSlots(
  bannerId: number,
  slots: { lang: BannerLang; device: BannerDevice }[],
) {
  for (const { lang, device } of slots) {
    const inSlot = placements.filter(
      (p) => p.lang === lang && p.device === device,
    )
    if (inSlot.some((p) => p.bannerId === bannerId)) continue
    const max = Math.max(0, ...inSlot.map((p) => p.position))
    placements.push({ lang, device, bannerId, position: max + 1 })
  }
}

function slotView(lang: BannerLang, device: BannerDevice) {
  return placements
    .filter((p) => p.lang === lang && p.device === device)
    .sort((a, b) => a.position - b.position)
    .map((p) => ({
      position: p.position,
      banner: banners.find((b) => b.id === p.bannerId),
    }))
    .filter(
      (row): row is { position: number; banner: StoredBanner } =>
        row.banner !== undefined && statusOf(row.banner) !== 'ENDED',
    )
    .map((row) => ({ position: row.position, banner: view(row.banner) }))
}

function invalid(field: string) {
  return HttpResponse.json(
    {
      type: 'invalid-request',
      title: 'invalid-request',
      status: 400,
      detail: `${field} is invalid`,
      errors: [{ field, message: 'invalid' }],
    },
    { status: 400 },
  )
}

/**
 * 멀티파트에 `file` 파트가 있는가. 테스트(jsdom)의 `FormData` 본문은 Node 파서가 거절하므로 그때는 원문에서
 * 파트 머리를 찾는다 — 같이보기 포스터 목(`readCoverPart`)과 같은 사정이다.
 */
async function hasFilePart(request: Request) {
  const raw = request.clone()
  try {
    const file = (await request.formData()).get('file')
    return file !== null && typeof file !== 'string'
  } catch {
    return (await raw.text()).includes('name="file"')
  }
}

export const mainBannerHandlers: RequestHandler[] = [
  http.post('*/v1/main-banner-images', async ({ request }) => {
    if (!(await hasFilePart(request))) return invalid('file')
    const key = `main-banner/upload-${nextId++}/image`
    return HttpResponse.json(
      { imageAssetKey: key, imageUrl: imageUrlOf(key) },
      { status: 201 },
    )
  }),

  http.get('*/v1/main-banners', () => {
    const top = banners.filter((b) => b.kind === 'COWATCH_TOP')
    const rest = banners
      .filter((b) => b.kind !== 'COWATCH_TOP')
      .sort((a, b) => b.createdAt.localeCompare(a.createdAt))
    return HttpResponse.json([...top, ...rest].map(view))
  }),

  http.get('*/v1/main-banners/:id', ({ params }) => {
    const banner = banners.find((b) => b.id === Number(params.id))
    return banner
      ? HttpResponse.json(view(banner))
      : problem(404, 'banner-not-found', 'no banner')
  }),

  http.post('*/v1/main-banners', async ({ request }) => {
    const body = (await request.json().catch(() => ({}))) as Record<
      string,
      unknown
    >
    const field = invalidField(body, true)
    if (field) return invalid(field)
    const now = new Date().toISOString()
    const banner: StoredBanner = {
      id: nextId++,
      kind: 'IMAGE',
      pcImageAssetKey: body.pcImageAssetKey as string,
      mobileImageAssetKey: body.mobileImageAssetKey as string,
      linkUrl: body.linkUrl as string,
      text: textOf(body),
      startsAt: typeof body.startsAt === 'string' ? body.startsAt : now,
      endsAt: typeof body.endsAt === 'string' ? body.endsAt : null,
      createdAt: now,
    }
    banners.push(banner)
    addToSlots(banner.id, body.addToSlots as Placement[])
    return HttpResponse.json(view(banner), { status: 201 })
  }),

  http.put('*/v1/main-banners/:id', async ({ params, request }) => {
    const banner = banners.find((b) => b.id === Number(params.id))
    if (!banner) return problem(404, 'banner-not-found', 'no banner')
    if (banner.kind === 'COWATCH_TOP')
      return problem(409, 'banner-not-editable', 'cowatch top')
    const body = (await request.json().catch(() => ({}))) as Record<
      string,
      unknown
    >
    const field = invalidField(body, false)
    if (field) return invalid(field)
    if (typeof body.pcImageAssetKey === 'string')
      banner.pcImageAssetKey = body.pcImageAssetKey
    if (typeof body.mobileImageAssetKey === 'string')
      banner.mobileImageAssetKey = body.mobileImageAssetKey
    banner.linkUrl = body.linkUrl as string
    banner.text = textOf(body)
    if (typeof body.startsAt === 'string') banner.startsAt = body.startsAt
    banner.endsAt = typeof body.endsAt === 'string' ? body.endsAt : null
    addToSlots(banner.id, body.addToSlots as Placement[])
    return HttpResponse.json(view(banner))
  }),

  http.delete('*/v1/main-banners/:id', ({ params }) => {
    const banner = banners.find((b) => b.id === Number(params.id))
    if (!banner) return problem(404, 'banner-not-found', 'no banner')
    if (banner.kind === 'COWATCH_TOP')
      return problem(409, 'banner-not-editable', 'cowatch top')
    banners = banners.filter((b) => b !== banner)
    placements = placements.filter((p) => p.bannerId !== banner.id)
    return new HttpResponse(null, { status: 204 })
  }),

  http.get('*/v1/main-banner-slots/:lang/:device', ({ params }) => {
    if (!isLang(params.lang) || !isDevice(params.device)) return invalid('slot')
    return HttpResponse.json(slotView(params.lang, params.device))
  }),

  http.put(
    '*/v1/main-banner-slots/:lang/:device',
    async ({ params, request }) => {
      const { lang, device } = params
      if (!isLang(lang) || !isDevice(device)) return invalid('slot')
      const body = (await request.json().catch(() => ({}))) as {
        bannerIds?: unknown
      }
      const ids = body.bannerIds
      if (
        !Array.isArray(ids) ||
        new Set(ids).size !== ids.length ||
        !ids.every((id) => {
          const banner = banners.find((b) => b.id === id)
          return banner !== undefined && statusOf(banner) !== 'ENDED'
        })
      ) {
        return invalid('bannerIds')
      }
      placements = [
        ...placements.filter((p) => !(p.lang === lang && p.device === device)),
        ...(ids as number[]).map((bannerId, index) => ({
          lang,
          device,
          bannerId,
          position: index + 1,
        })),
      ]
      return HttpResponse.json(slotView(lang, device))
    },
  ),

  http.get('*/v1/core-settings/main-banner-spotlight', () =>
    HttpResponse.json({ enabled: spotlightOn }),
  ),

  http.put('*/v1/core-settings/main-banner-spotlight', async ({ request }) => {
    const body = (await request.json().catch(() => null)) as {
      enabled?: unknown
    } | null
    if (typeof body?.enabled !== 'boolean') return invalid('enabled')
    spotlightOn = body.enabled
    return HttpResponse.json({ enabled: spotlightOn })
  }),

  // cowatch-api 공개 로비 — 1위 방 하나만 흉내 낸다(정렬·필터는 보지 않는다).
  http.get('*/v1/visitors/rooms', () =>
    HttpResponse.json({
      items: topRoom ? [topRoom] : [],
      facets: { animes: [] },
      nextCursor: null,
      total: topRoom ? 1 : 0,
    }),
  ),
]
