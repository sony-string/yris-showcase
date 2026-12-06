import { MASK_TOKEN } from '@/components/review/masking'

/**
 * 검수 작업대 목 데이터.
 *
 * 어드민 서버 계약(경로·필드·오류 형태)과 파이프라인 계약 봉투(`{ view: … }`)를 그대로 흉내
 * 낸다 — 목이 계약의 예시 데이터라 여기서 형태가 어긋나면 화면이 실서버에서 처음 깨진다.
 * 카드 지목 표면은 파이프라인 쪽이 아직 미완이라, 확정된 형태대로 이 픽스처가 대신 선다.
 */

export const BLOCK_PAYLOADS: Record<string, unknown> = {
  'episode-summary': {
    view: {
      epNum: 12,
      epTitle: '마지막 신호',
      synopsisText: `폭풍을 뚫고 도착한 하늘 기록소의 문을 연 것은 ${MASK_TOKEN}였고, 관측대는 사라진 항로의 좌표를 되찾기 위해 마지막 신호를 추적한다.`,
      summaryBase: [
        {
          title: '기록소 개방',
          description:
            '봉인된 성도 기록소가 열리며 오래된 항로가 모습을 드러낸다.',
        },
        {
          title: '누락된 좌표',
          description: `지도에서 지워진 좌표가 등대의 잔광과 연결되어 있음이 밝혀진다. ${MASK_TOKEN}의 연대는 3차 대항해기로 추정된다.`,
        },
        {
          title: '다음 관측',
          description:
            '관측대는 새벽이 오기 전 마지막 신호를 따라가기로 결정한다.',
        },
      ],
    },
  },
  'character-graph': {
    view: {
      animeTitle: '별빛 수집가',
      seasonId: 1,
      episodeId: 12,
      episodeAbsolute: 12,
      imageMode: 'text',
      relationType: [
        { name: '항해 동료', color: '#2563eb' },
        { name: '추적', color: '#aa2d00' },
      ],
      // 감정 선의 이름은 계약이 네 값으로 고정한다(호감·적대·중립·복합).
      relationLine: [
        { name: '호감', type: 'solid' },
        { name: '적대', type: 'zigzag' },
        { name: '중립', type: 'dashed' },
      ],
      characters: [
        {
          name: '리안',
          alias: '관측대장',
          image: null,
          color: '#3b82f6',
          groupTag: ['관측대', '항해사'],
          description: '사라진 항로를 쫓는 관측대의 대장.',
          subDescription: [
            { title: '첫 등장', content: '1화 · 남쪽 항구' },
            { title: '12화 행동', content: '기록소 개방을 지휘한다.' },
          ],
          relations: [
            {
              characterName: '세라',
              tag: ['항해 동료', '호감'],
              description: '기록소 열쇠를 두고 손을 잡는다.',
            },
          ],
        },
        {
          name: '세라',
          alias: '마지막 사서',
          image: null,
          color: '#f59e0b',
          groupTag: ['기록소'],
          description: '기록소의 마지막 사서. 봉인의 조건을 혼자 알고 있다.',
          subDescription: [{ title: '첫 등장', content: '4화 · 기록소 계단' }],
          relations: [
            {
              characterName: '리안',
              tag: ['항해 동료', '호감'],
              description: '관측대장의 판단을 믿고 봉인의 조건을 넘긴다.',
            },
            {
              characterName: '카일',
              tag: ['추적', '적대'],
              description: '항로도를 노리는 상대라 거리를 둔다.',
            },
          ],
        },
        {
          name: '카일',
          alias: '밀항단 두목',
          image: null,
          color: '#64748b',
          groupTag: ['밀항단'],
          description: '항로도를 팔아넘기려는 밀항단의 우두머리.',
          subDescription: [{ title: '첫 등장', content: '7화 · 남쪽 해협' }],
          relations: [
            {
              characterName: '리안',
              tag: ['추적', '적대'],
              description: '관측대의 항로를 뒤쫓는다.',
            },
          ],
        },
      ],
    },
  },
  'season-summary': {
    view: {
      season: [
        {
          seasonNum: 1,
          summaryTitle: '항로를 잃은 관측대',
          startEpNum: 1,
          endEpNum: 8,
          summaryDescription:
            '관측대가 사라진 항로의 흔적을 좇아 남쪽 해협까지 내려간 구간.',
        },
        {
          seasonNum: 2,
          summaryTitle: '기록소로 가는 길',
          startEpNum: 9,
          endEpNum: 12,
          summaryDescription:
            '등대의 잔광에서 좌표의 실마리를 얻어 성도 기록소에 이르기까지의 여정.',
        },
      ],
    },
  },
  'clue-board': {
    view: {
      seasonId: 2,
      episodeId: 12,
      episodeAbsolute: 12,
      clue: [
        {
          title: '등대의 잔광',
          seasonNumber: 1,
          episodeNumber: 9,
          description: '9화에서 스친 잔광이 좌표의 열쇠였다.',
        },
        {
          title: '지워진 해도',
          seasonNumber: 1,
          episodeNumber: 6,
          description: '남쪽 해협의 해도에서 한 구획만 깨끗이 지워져 있었다.',
        },
        {
          title: '봉인의 조건',
          seasonNumber: 2,
          episodeNumber: 10,
          description: '기록소의 봉인은 관측대장의 열쇠로만 풀린다.',
        },
        {
          title: '밀항단의 내통',
          seasonNumber: 2,
          episodeNumber: 11,
          description: '항로가 새어 나간 시점이 관측대 회의 직후와 겹친다.',
        },
      ],
    },
  },
  timeline: {
    view: {
      seasonId: 2,
      episodeId: 12,
      episodeAbsolute: 12,
      timeline: [
        {
          title: '해협 이탈',
          seasonNumber: 2,
          episodeNumber: 10,
          description: '관측대가 밀항단의 추격을 뿌리치고 북상한다.',
        },
        {
          title: '잔광 해석',
          seasonNumber: 2,
          episodeNumber: 11,
          description: '등대 잔광의 파장에서 좌표 조각이 나온다.',
        },
        {
          title: '기록소 개방',
          seasonNumber: 2,
          episodeNumber: 12,
          description: '봉인이 풀리고 항로도가 드러난다.',
        },
        {
          title: '항로 재계산',
          seasonNumber: 2,
          episodeNumber: 12,
          description: '관측대가 새 좌표를 계산한다.',
        },
      ],
    },
  },
  'music-releases': {
    view: {
      seasonId: 2,
      episodeId: 12,
      episodeAbsolute: 12,
      music: [
        {
          title: '별의 항로',
          type: 'OP',
          youtubeLink: 'https://youtube.com/watch?v=mock-op',
          spotifyLink: 'https://open.spotify.com/track/mock-op',
        },
        {
          title: '잔광',
          type: 'ED',
          youtubeLink: 'https://youtube.com/watch?v=mock-ed',
          spotifyLink: '',
        },
        {
          title: '기록소의 문',
          type: '삽입곡',
          youtubeLink: '',
          spotifyLink: 'https://open.spotify.com/track/mock-insert',
        },
      ],
    },
  },
  'world-memo': {
    view: {
      seasonId: 2,
      episodeId: 12,
      episodeAbsolute: 12,
      worldMemo: [
        {
          title: '성도 기록소',
          description:
            '항해 기록을 봉인해 두는 탑. 열쇠는 관측대장에게만 주어진다.',
        },
        {
          title: '3차 대항해기',
          description: '지금의 해도가 만들어진 시대. 좌표 표기법이 다르다.',
        },
        {
          title: '등대 잔광',
          description:
            '봉인된 항로가 남기는 빛의 잔상. 파장으로 좌표를 담는다.',
        },
        {
          title: '밀항단',
          description: '해도를 사고파는 무리. 관측대와는 오래된 앙숙이다.',
        },
      ],
    },
  },
  'battle-record': {
    view: {
      note: '12화까지 시작된 전투를 기록 형식으로 정리합니다. 결과·영향은 전투가 끝난 뒤 공개됩니다.',
      battle: [
        {
          startEp: 10,
          endEp: 11,
          title: '해협 교전',
          titleSub: '잔광 추격전',
          place: '남쪽 해협',
          cause: '항로도 탈취 시도',
          sidesLabel: '교전 세력',
          sides: [
            {
              name: '관측대',
              forces: [
                { role: '지휘', members: ['리안'] },
                { role: '참여', members: ['세라', '관측대 항해조'] },
              ],
            },
            {
              name: '밀항단',
              forces: [
                { role: '수괴', members: ['카일'] },
                { role: '병력', members: ['밀항단 선단 3척'] },
              ],
            },
          ],
          result: '관측대 우세 — 항로도 절반이 소실된다.',
          aftermath: ['해도 복원 작업 착수', '남쪽 해협 항로 봉쇄'],
        },
        {
          startEp: 12,
          endEp: null,
          title: '기록소 봉쇄',
          titleSub: '문 앞의 대치',
          place: '하늘 기록소',
          cause: '봉인 개방 저지',
          sidesLabel: '교전 세력',
          sides: [
            {
              name: '관측대',
              forces: [{ role: '지휘', members: ['리안'] }],
            },
            {
              name: '기록소 수호대',
              forces: [{ role: '병력', members: ['봉인 수호대'] }],
            },
          ],
          result: '',
          aftermath: [],
        },
      ],
    },
  },
  'deduction-board': {
    view: {
      title: '누락된 좌표 추론',
      sub: '1–12화에서 확인된 것과 아직 확인되지 않은 것을 갈라 세웁니다.',
      scope: '1–12화 누적',
      columns: {
        fact: [
          {
            title: '기록소는 12화에 열렸다',
            detail: '봉인 해제 장면이 직접 나온다.',
          },
          {
            title: '항로도는 절반이 소실됐다',
            detail: '11화 교전 직후 확인된다.',
          },
        ],
        evidence: [
          {
            title: '등대 잔광의 파장 기록',
            detail: '9화 관측 일지에 남아 있다.',
          },
        ],
        inference: [
          {
            title: '좌표는 3차 대항해기의 것',
            detail: '표기법이 지금 해도와 다르다.',
          },
        ],
        suspicion: [
          {
            title: '밀항단의 내통자가 있다',
            detail: '아직 근거가 확인되지 않았다.',
          },
        ],
      },
    },
  },
  'ability-table': {
    view: {
      block: '관측 능력 정리',
      rangeLabel: '1–12화',
      caption: '근거가 확인된 범위만 채운다.',
      rows: [
        {
          user: '리안',
          ability: '성도 판독',
          description: '항로도를 눈으로 읽어 좌표를 되짚는다.',
        },
        {
          user: '세라',
          ability: '기록 복원',
          description: '지워진 해도 구획을 잔광으로 되살린다.',
        },
        {
          user: '카일',
          ability: '해류 읽기',
          description: '해류의 흐름만으로 배의 항로를 짐작한다.',
        },
      ],
    },
  },
}

export interface CardTargetFixture {
  viewPath: string
  editableFields: string[]
  foldKey: string | null
  factPath: string | null
  episodeOrdinal: number | null
  factCardCount: number
  sourceEditable: boolean
  removable: boolean
  sources: CardSourceFixture[] | null
}

export interface CardSourceFixture {
  foldKey: string
  episodeOrdinal: number
  factPath: string
  fields: Record<string, unknown>
}

/**
 * 카드 대응 한 행 — 근원 방식 가능 여부는 서버 판정의 사본이다.
 *
 * 언어는 보지 않는다(한국어 뷰에서도 근원 방식이 열린다). 원천 사실 고치기는 고칠 필드가 있어야
 * 하고, 재개전 카드(접기 키에 `#` 접미)는 지울 수 없다. 같은 사실이 낸 카드 수는 목록을 다 만든
 * 뒤 센다. 두 언어 뷰가 같은 접기 키를 쓰므로 원어 형제의 같은 카드를 찾을 수 있다.
 */
function cardTarget(
  viewPath: string,
  editableFields: string[],
  foldKey: string | null,
  episodeOrdinal = 1,
  fields: Record<string, unknown> = {},
): CardTargetFixture {
  const hasFact = foldKey !== null
  return {
    viewPath,
    editableFields,
    foldKey,
    factPath: hasFact ? viewPath : null,
    episodeOrdinal: hasFact ? episodeOrdinal : null,
    factCardCount: 1,
    sourceEditable: hasFact && editableFields.length > 0,
    removable: hasFact && !foldKey.includes('#'),
    // 합쳐지지 않은 카드 — 회차 사실 하나가 카드 값 그대로다.
    sources: hasFact
      ? [{ foldKey, episodeOrdinal, factPath: viewPath, fields }]
      : null,
  }
}

/**
 * 합쳐진 카드 — 4화에 처음 나온 사실과 9화 증분 사실이 한 카드로 접혔다. 9화 사실은 다른 저장
 * 키다(표기별로 갈린 사실이 대표 하나로 묶인 카드). 회차별 사실은 원문(영어)이라 한국어
 * 뷰에서도 이 값이 원천 사실 고치기의 현재 값이다.
 */
const MERGED_SUMMARY_SOURCES: CardSourceFixture[] = [
  {
    foldKey: 'episode-summary-summaryBase-1',
    episodeOrdinal: 4,
    factPath: 'summaryBase.0',
    fields: { title: 'Missing chart', description: 'The chart vanished.' },
  },
  {
    foldKey: 'episode-summary-summaryBase-1-alt',
    episodeOrdinal: 9,
    factPath: 'summaryBase.0',
    fields: { description: 'Later the crew finds a copy.' },
  },
]

function withFactCardCounts(cards: CardTargetFixture[]): CardTargetFixture[] {
  return cards.map((card) => ({
    ...card,
    factCardCount:
      card.foldKey === null
        ? 1
        : cards.filter((other) => other.foldKey === card.foldKey).length,
  }))
}

/**
 * 본문 카드의 지목 표면 — 계약 뷰(`v_review_card_target`)가 내는 모양 그대로다.
 *
 * 자리는 게시본 봉투가 아니라 **캐논 본문 기준**이고(`summaryBase.1` — `view.` 접두어 없음),
 * 계약은 배열 항목 카드에만 행을 낸다 — 리드 문장·안내 문장 같은 본문 최상위 값은 행이 없다.
 * 원천이 다른 탭인 값(표시명은 글로서리, 링크는 삽입곡 탭)은 고칠 수 있는 필드에서 빠진다.
 * 빠진 행·칸은 화면이 그린 카드 기준으로 채운다(`withFallbackCardTargets`).
 */
function pickFields(item: unknown, fields: string[]) {
  const source =
    typeof item === 'object' && item !== null
      ? (item as Record<string, unknown>)
      : {}
  return Object.fromEntries(
    fields.filter((field) => field in source).map((f) => [f, source[f]]),
  )
}

export function cardTargetsOf(blockType: string): CardTargetFixture[] {
  return withFactCardCounts(cardRowsOf(blockType))
}

function cardRowsOf(blockType: string): CardTargetFixture[] {
  const view = (BLOCK_PAYLOADS[blockType] as { view: Record<string, unknown> })
    .view
  const list = (key: string, editableFields: string[]) =>
    (view[key] as unknown[]).map((item, index) =>
      cardTarget(
        `${key}.${index}`,
        editableFields,
        `${blockType}-${key}-${index}`,
        index + 1,
        pickFields(item, editableFields),
      ),
    )

  if (blockType === 'episode-summary') {
    const [first, second] = list('summaryBase', ['title', 'description'])
    return [
      first,
      { ...second, sources: MERGED_SUMMARY_SOURCES },
      // 마지막 카드만 예외 — 고칠 필드가 빈 행이다. 화면이 카드의 모든 칸으로 넓히는지 목이 지킨다.
      // 원천 사실도 지목할 수 없는 카드(접기 키 없음)라 이 뷰만 고치기만 열린다.
      cardTarget('summaryBase.2', [], null),
    ]
  }
  if (blockType === 'character-graph') {
    // 표시명은 글로서리 교정이 맡는 값이라 고칠 수 있는 필드에 들지 않는다. 첫 카드는 출처가 아직
    // 붙지 않은 카드다(다음 잡 전) — 원천 사실 고치기가 닫힌다.
    const [first, ...rest] = list('characters', ['alias', 'description'])
    return [{ ...first, sources: null, sourceEditable: false }, ...rest]
  }
  if (blockType === 'season-summary') {
    // 시즌 제목은 코드가 만들고 본문은 롤링 요약이라 교정 대상 사실이 없다 — 실데이터와 같이 0건.
    return []
  }
  if (blockType === 'clue-board') {
    return list('clue', ['title', 'description'])
  }
  if (blockType === 'timeline') {
    // 압축 카드가 원문 항목을 대체한 타임라인은 계약이 지목 행을 걷어낸다 — 실데이터와 같이 0건.
    return []
  }
  if (blockType === 'music-releases') {
    // 링크 주소는 삽입곡 링크 탭이 맡는 값이라 제외한다.
    return list('music', ['title'])
  }
  if (blockType === 'world-memo') {
    return list('worldMemo', ['title', 'description'])
  }
  if (blockType === 'battle-record') {
    // 실서버처럼 목록 값(`aftermath`)도 고칠 수 있는 필드에 든다 — 폼이 형태를 지키는지 목이 지킨다.
    return list('battle', [
      'title',
      'titleSub',
      'place',
      'cause',
      'result',
      'aftermath',
    ])
  }
  if (blockType === 'deduction-board') {
    const columns = view.columns as Record<string, unknown[]>
    // 추론 보드는 대상 한 명의 칸 여럿이 사실 하나다 — 열이 달라도 같은 순번은 같은 사실로 둔다.
    return Object.keys(columns).flatMap((column) =>
      columns[column].map((_, index) =>
        cardTarget(
          `columns.${column}.${index}`,
          ['title', 'detail'],
          `deduction-board-suspect-${index}`,
        ),
      ),
    )
  }
  if (blockType === 'ability-table') {
    // 사용자 이름은 글로서리 교정이 맡는 값이라 제외한다.
    return list('rows', ['ability', 'description'])
  }
  return []
}

export interface MockVersion {
  version: number
  isActive: boolean
  status: string
  createdAt: string | null
  versionPublishedAt: string | null
  adminEdited: boolean
  payload: unknown
}

export interface MockCommand {
  commandId: string
  commandType: string
  targetLabel: string
  createdAt: string
  /** 아래 셋은 서버가 나중에 더한 칸 — 고정물 명령은 비워 두고 직렬화가 null로 채운다. */
  actorName?: string | null
  sourceFact?: {
    blockType: string
    foldKey: string
    episodeOrdinal: number | null
    factPath: string | null
    itemDigest: string | null
    action: string
    scope: string
  } | null
  digestFailure?: { kind: string; failedAt: string | null } | null
}

export interface MockView {
  boundary: number
  lang: string
  blockType: string
  status: string
  signals: Record<string, boolean>
  /** 게이트 열은 계약 가산 전이라 실서버 응답에 없다 — 결손 케이스를 목이 낼 수 있어야 한다. */
  gate1Passed?: boolean
  gate2Passed?: boolean
  reasons: Record<string, unknown>
  quality: {
    decision: string | null
    stopReason: string | null
    findings: unknown[] | null
  }
  sourceQuality?: {
    decision: string | null
    stopReason: string | null
    findings: unknown[] | null
  } | null
  hallucination?: {
    reasonCode: string | null
    count: number | null
    claims: string[]
  } | null
  releasedBy?: string | null
  releasedAt?: string | null
  maskTokenCount: number
  maskedSurfaces: string[]
  quarantineConfirmedBy: string | null
  quarantineConfirmedAt: string | null
  generatedTraceUrl: string | null
  cardTargets: CardTargetFixture[]
  adminEdited: boolean
  versions: MockVersion[]
  commands: MockCommand[]
  /** 게시 탭이 억제한 뷰 — 대표 판 지정이 계약 예외로 거절된다(sr 사유 `suppressed`). */
  isSuppressed?: boolean
  /** 「사실만 반영」 뒤 다음 증분 잡에서 다시 만들어질 뷰. */
  rebuildPending?: boolean
  rebuildPendingAt?: string | null
  rebuildPendingOrigin?: 'fact' | 'reveal' | 'both' | null
  /** 대표가 사람 수정본이라 새 판을 비교해 골라야 하는 뷰. */
  revisitView?: boolean
}

const NO_SIGNALS = {
  forwardBleed: false,
  harness: false,
  enrichedAuto: false,
  nameAuto: false,
  maskingFallback: false,
  isolation: false,
}

function cleanVersions(blockType: string, status: string): MockVersion[] {
  return [
    {
      version: 1,
      isActive: true,
      status,
      createdAt: '2026-08-13T11:20:00Z',
      versionPublishedAt: null,
      adminEdited: false,
      payload: BLOCK_PAYLOADS[blockType],
    },
  ]
}

function cleanView(
  boundary: number,
  lang: string,
  blockType: string,
  status = 'validated',
): MockView {
  return {
    boundary,
    lang,
    blockType,
    status,
    signals: { ...NO_SIGNALS },
    // 게이트 열은 계약 가산 전이라 실서버 응답에 없다 — 결손이 기본값이다.
    reasons: {},
    quality: { decision: 'pass', stopReason: 'pass', findings: [] },
    maskTokenCount: 0,
    maskedSurfaces: [],
    quarantineConfirmedBy: null,
    quarantineConfirmedAt: null,
    generatedTraceUrl: `https://langfuse.example.com/trace/view-${boundary}-${lang}-${blockType}`,
    cardTargets: cardTargetsOf(blockType),
    adminEdited: false,
    versions: cleanVersions(blockType, status),
    commands: [],
  }
}

/** 12화·KO 회차별 요약 — 신호 2건·지적 4자리·사유 결손·미소화 명령·카드 지목이 모두 있는 뷰. */
function episodeSummaryUnderReview(): MockView {
  const base = cleanView(12, 'ko', 'episode-summary')
  return {
    ...base,
    signals: { ...NO_SIGNALS, harness: true, nameAuto: true },
    reasons: {
      harness: {
        code: 'no_progress',
        roundsAttempted: 2,
        repairAdopted: false,
      },
    },
    maskTokenCount: 2,
    maskedSurfaces: ['블랙 록', '서던 크로스'],
    adminEdited: true,
    versions: [
      {
        version: 6,
        isActive: true,
        status: 'validated',
        createdAt: '2026-08-14T02:40:00Z',
        versionPublishedAt: null,
        adminEdited: true,
        payload: BLOCK_PAYLOADS['episode-summary'],
      },
      {
        version: 5,
        isActive: false,
        status: 'approved',
        createdAt: '2026-08-09T21:44:00Z',
        versionPublishedAt: null,
        adminEdited: false,
        payload: {
          view: {
            epNum: 12,
            epTitle: '이번 회차 요약 (v5)',
            synopsisText: '기록소 개방 직전까지의 v5 본문.',
            summaryBase: [
              { title: '기록소 접근', description: 'v5 판의 서술.' },
            ],
          },
        },
      },
      {
        version: 4,
        isActive: false,
        status: 'approved',
        createdAt: '2026-08-02T14:20:00Z',
        versionPublishedAt: null,
        adminEdited: false,
        payload: {
          view: {
            epNum: 12,
            epTitle: '이번 회차 요약 (v4)',
            synopsisText: 'v4 본문.',
            summaryBase: [{ title: '항로 추적', description: 'v4 판의 서술.' }],
          },
        },
      },
    ],
  }
}

/** 12화·KO 시즌별 요약 — 미소화 명령이 남아 승인 자격이 서버 재료로 막히는 뷰. */
function seasonSummaryWithCommands(): MockView {
  const base = cleanView(12, 'ko', 'season-summary')
  return {
    ...base,
    commands: [
      {
        commandId: 'cmd-9001',
        commandType: 'delta_correct',
        targetLabel: '12화 · KO · 시즌별 요약',
        createdAt: '2026-08-13T20:11:00Z',
      },
      {
        commandId: 'cmd-9002',
        commandType: 'retranslate',
        targetLabel: '12화 · KO · 시즌별 요약',
        createdAt: '2026-08-13T21:02:00Z',
      },
    ],
  }
}

/** 12화·KO 최근 타임라인 — 검역(누출 의심)이 걸려 사람이 풀어야 하는 뷰. */
function timelineQuarantined(): MockView {
  const base = cleanView(12, 'ko', 'timeline', 'draft')
  return {
    ...base,
    signals: { ...NO_SIGNALS, forwardBleed: true },
    reasons: {
      forwardBleed: {
        evidence: [
          { line: 3, futureOrdinal: 14, evidenceValid: true },
          { line: 7, futureOrdinal: 15, evidenceValid: false },
        ],
        evidenceFacts: [
          {
            futureOrdinal: 14,
            source: 'subtitle',
            content: '기록소가 개방되어 항로도의 나머지 절반이 공개된다.',
          },
          {
            futureOrdinal: 15,
            source: 'wiki',
            content: '서던 크로스의 정체가 밝혀진다.',
          },
        ],
      },
    },
  }
}

/** 12화·KO 전투 기록 — 참고 축 겹 데모: 환각 자문(비차단) + 원어 형제 fail(동반 승인 전 확인). */
function battleRecordAdvisoryStack(): MockView {
  const base = cleanView(12, 'ko', 'battle-record')
  return {
    ...base,
    hallucination: {
      reasonCode: 'hallucination',
      count: 1,
      claims: [
        'The captain reveals the hidden half of the sea chart during the final battle.',
      ],
    },
    sourceQuality: {
      decision: 'fail',
      stopReason: 'no_progress',
      findings: [
        {
          criterion: 'specificity',
          target: 'Secret Execution',
          reason: '원작 표기 「Secret Execution Order」를 축약 서술로 대체했다',
          repairNote: '실증된 고유 명칭을 그대로 쓴다',
        },
      ],
    },
  }
}

/** 12화·KO 능력 정리 — 격리(산출 불량). 격리 시점 본문에 위반 행(rows[3])이 그대로 남아 있다. */
function abilityTableIsolated(): MockView {
  const base = cleanView(12, 'ko', 'ability-table', 'draft')
  const payload = structuredClone(BLOCK_PAYLOADS['ability-table']) as {
    view: { rows: Record<string, unknown>[] }
  }
  // 규격 위반의 실물 — description 키 자체가 빠진 행. 빈 문자열(정상 상태)과 다른 결손이다.
  payload.view.rows.push({ user: '무명 항해사', ability: '별자리 감각' })
  return {
    ...base,
    signals: { ...NO_SIGNALS, isolation: true },
    reasons: {
      isolation: {
        code: 'schema_reject',
        marker: 'schema_reject',
        errors: ['view.rows[3].description: required 누락'],
      },
    },
    versions: [{ ...base.versions[0], payload }],
  }
}

/** 11화·KO 세계관 메모 — 격리 overlay 갈래. 본문은 온전한데 필러 배지 산출만 떨어진 뷰. */
function worldMemoOverlayIsolated(): MockView {
  const base = cleanView(11, 'ko', 'world-memo', 'draft')
  return {
    ...base,
    signals: { ...NO_SIGNALS, isolation: true },
    reasons: {
      isolation: {
        code: 'overlay_schema_reject',
        marker: 'schema_reject',
        errors: ['filler_overlay.view.badges[1].episodeRef: required 누락'],
      },
    },
  }
}

/** 12화·KO 증거/추론 보드 — 차단 항목은 없고 참고 축(품질 판정)만 어긋난 뷰. */
function deductionBoardQualityFail(): MockView {
  const base = cleanView(12, 'ko', 'deduction-board')
  return {
    ...base,
    quality: {
      decision: 'fail',
      stopReason: 'k_reached',
      findings: [
        {
          criterion: 'coverage',
          target: '의심 열',
          reason: '근거 없는 추정이 섞였다',
          repairNote: '근거가 있는 항목만 남긴다',
        },
      ],
    },
  }
}

/** 12화·KO 인물 관계도 — 재생성 신판이 자동 대표가 되고 직전 판이 계속 게시 중인 뷰. */
function characterGraphRegen(): MockView {
  const base = cleanView(12, 'ko', 'character-graph')
  return {
    ...base,
    versions: [
      {
        version: 3,
        isActive: true,
        status: 'validated',
        createdAt: '2026-08-14T01:10:00Z',
        versionPublishedAt: null,
        adminEdited: false,
        payload: BLOCK_PAYLOADS['character-graph'],
      },
      {
        version: 2,
        isActive: false,
        status: 'published',
        createdAt: '2026-08-01T10:00:00Z',
        versionPublishedAt: '2026-08-02T09:00:00Z',
        adminEdited: false,
        payload: BLOCK_PAYLOADS['character-graph'],
      },
    ],
  }
}

/** 12화·KO 삽입곡 정리 — 대표 판이 게시 중이라 대표 지정이 잠긴 뷰. */
function musicReleasesPublished(): MockView {
  const base = cleanView(12, 'ko', 'music-releases', 'published')
  return {
    ...base,
    versions: [
      {
        version: 2,
        isActive: true,
        status: 'published',
        createdAt: '2026-08-05T09:00:00Z',
        versionPublishedAt: '2026-08-06T09:00:00Z',
        adminEdited: false,
        payload: BLOCK_PAYLOADS['music-releases'],
      },
      {
        version: 1,
        isActive: false,
        status: 'approved',
        createdAt: '2026-07-30T09:00:00Z',
        versionPublishedAt: null,
        adminEdited: false,
        payload: BLOCK_PAYLOADS['music-releases'],
      },
    ],
  }
}

export const MOCK_ANIME_ID = 12
export const MOCK_MAX_BOUNDARY = 12

/** 초기 목 상태. 조작 핸들러가 이 사본을 고치므로 테스트마다 새로 만든다. */
/** 11화·KO 회차별 요약 — 신호는 꺼졌는데 자동 수리 이력이 남은 뷰(참고 카드로만 선다). 다시 만들어질 예정이다. */
function episodeSummaryRepairedHistory(): MockView {
  const base = cleanView(11, 'ko', 'episode-summary')
  return {
    ...base,
    // 「사실만 반영」이 원천 사실을 바꿔 다음 증분 잡에서 다시 만들어질 뷰 — 승인은 막지 않는다.
    rebuildPending: true,
    rebuildPendingAt: '2026-10-19T08:00:00Z',
    rebuildPendingOrigin: 'fact',
    reasons: {
      harness: {
        code: 'repaired',
        roundsAttempted: 1,
        repairAdopted: true,
      },
    },
  }
}

/** 11화·KO 인물 관계도 — 자동 심판 무판정(판정 NULL ≠ 불합격). 지적 목록도 기록 자체가 없다. */
function characterGraphNoJudge(): MockView {
  const base = cleanView(11, 'ko', 'character-graph')
  return {
    ...base,
    quality: {
      decision: null,
      stopReason: 'judge_unavailable',
      findings: null,
    },
  }
}

/** 12화·EN 회차별 요약 — 게이트 열이 실린 응답(계약 가산 뒤 모양). 값이 참이면 카드가 서지 않는지 지킨다. */
function episodeSummaryEnWithGates(): MockView {
  return {
    ...cleanView(12, 'en', 'episode-summary'),
    gate1Passed: true,
    gate2Passed: true,
  }
}

/**
 * 원어(EN) 형제를 채운다 — 파이프라인은 원어를 먼저 만들므로 실서버의 번역 뷰에는 원어 행이
 * 언제나 있고, 서버는 형제가 없으면 승인을 막는다. 픽스처가 따로 만든 형제(11화 단서 보드의
 * draft 원어)는 그대로 두고, 없는 자리만 KO와 같은 단계의 깨끗한 원어로 세운다.
 */
function withSourceSiblings(list: MockView[]): MockView[] {
  const siblings = list
    .filter((view) => view.lang === 'ko')
    .filter(
      (view) =>
        !list.some(
          (row) =>
            row.lang === 'en' &&
            row.boundary === view.boundary &&
            row.blockType === view.blockType,
        ),
    )
    .map((view) => {
      const status =
        view.status === 'approved' || view.status === 'published'
          ? view.status
          : 'validated'
      const sibling = cleanView(view.boundary, 'en', view.blockType, status)
      // 게시 판에는 게시 시각이 있다 — 상태만 게시인 판은 실데이터에 없다.
      if (status === 'published') {
        sibling.versions[0].versionPublishedAt = '2026-08-13T12:00:00Z'
      }
      return sibling
    })
  // 원어 본문은 흉내 내지 않는다 — 형제는 한국어 픽스처 본문을 그대로 쓴다(원어 탭 문구 검증 용도가 아니다).
  return [...list, ...siblings]
}

/** 11화·KO 능력 정리 — 게시 탭이 억제한 뷰. 판이 둘이라 대표 지정 버튼이 서고, 계약 예외(억제 중)로 거절된다. */
function abilityTableSuppressed(): MockView {
  const base = cleanView(11, 'ko', 'ability-table')
  return {
    ...base,
    isSuppressed: true,
    versions: [
      ...base.versions,
      {
        version: 2,
        isActive: false,
        status: 'draft',
        createdAt: '2026-08-13T12:00:00Z',
        versionPublishedAt: null,
        adminEdited: false,
        payload: BLOCK_PAYLOADS['ability-table'],
      },
    ],
  }
}

export function createMockViews(): MockView[] {
  return withSourceSiblings([
    episodeSummaryUnderReview(),
    characterGraphRegen(),
    seasonSummaryWithCommands(),
    cleanView(12, 'ko', 'clue-board'),
    timelineQuarantined(),
    musicReleasesPublished(),
    {
      // 과거에 누출 검역이 걸렸다가 사람이 푼 승인 뷰 — 해제 이력은 헤더의 정체 표시로만 남는다.
      ...cleanView(12, 'ko', 'world-memo', 'approved'),
      releasedBy: '김민우',
      releasedAt: '2026-08-12T09:30:00Z',
    },
    battleRecordAdvisoryStack(),
    deductionBoardQualityFail(),
    abilityTableIsolated(),
    episodeSummaryRepairedHistory(),
    characterGraphNoJudge(),
    worldMemoOverlayIsolated(),
    episodeSummaryEnWithGates(),
    // 11화 단서 보드 — KO는 깨끗한데 원어(EN) 판이 아직 draft라 승인이 막히는 뷰(원어 동반 승인 가드).
    cleanView(11, 'ko', 'clue-board'),
    cleanView(11, 'en', 'clue-board', 'draft'),
    abilityTableSuppressed(),
  ])
}
