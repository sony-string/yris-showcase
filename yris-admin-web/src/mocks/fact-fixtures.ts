import type { FactEvidence, FactFieldRules } from '@/schemas/fact-list'

/**
 * 원천 사실 목록 목 데이터.
 *
 * 작품 12 하나에 화면의 모든 갈래(위험 셋·채점 전·채점 정보 없음·합쳐진 키·같은 키 둘·재개전
 * 키·전투·수집 삽입곡·쓰임 갈래·대기 명령 셋과 소화 실패)를 모은다. 접기 키는 블록 뷰 고정물의
 * 카드 키(`{블록}-{배열}-{번호}`)를 그대로 써서 블록 뷰 카드에서 사실 목록으로, 쓰인 뷰에서
 * 블록 뷰로 서로 오갈 수 있다. 작품 61은 성능 확인용 큰 고정물이다.
 */

export const FACT_MOCK_ANIME_ID = 12
/** 성능 확인용 — 진격의 거인 규모(대상 약 400·사실 1,500). */
export const FACT_LOAD_ANIME_ID = 61

/** 블록 뷰 원천 사실 고치기가 404를 받는 카드 출처 — 사실 목록의 값이 카드 출처와 다르다. */
export const STALE_SOURCE_FOLD_KEY = 'clue-board-clue-1'
/** 블록 뷰 원천 사실 고치기가 409를 받는 카드 출처 — 같은 회차에 같은 키 사실이 둘이다. */
export const AMBIGUOUS_SOURCE_FOLD_KEY = 'clue-board-clue-2'

export interface MockUsageItem {
  viewKey: string
  boundary: number
  lang: string
  blockType: string
  status: string
  adminEdited: boolean
  useKinds: string[]
  factPaths: string[]
}

export interface MockFact {
  block: string
  foldKey: string
  canonicalFoldKey: string
  labelEn: string
  labelKo: string | null
  episode: number
  ordinal: number
  kind: string
  lane: string
  fillerArcId: string | number | null
  payload: Record<string, unknown>
  origin: { kind: string; version: number | null; extractedAt: string | null }
  risk: {
    state: string
    forwardBleed: boolean
    hallucination: boolean
    hallucinationClaims: unknown[]
  }
  readOnly: boolean
  usage: { items: MockUsageItem[]; unknownViews: MockUnknownView[] }
  evidence: Omit<FactEvidence, 'episode' | 'block' | 'foldKey' | 'ordinal'>
}

export interface MockUnknownView {
  viewKey: string
  status: string
}

export interface MockFactCommand {
  commandId: string
  block: string
  foldKey: string
  /** 대상 전체 삭제는 null. */
  episode: number | null
  factPath: string | null
  action: 'correct' | 'remove'
  correctedFields: Record<string, unknown> | null
  itemDigest: string | null
  actorName: string
  createdAt: string
  digestFailure: { kind: string; failedAt: string | null } | null
  /** 대상 키의 경계 — 대상 전체 명령이 이 경계 이하 회차 사실에 붙는다. */
  boundary: number
}

/** 다른 어드민 — 「내 명령」이 아닌 행위자. */
export const OTHER_ADMIN = 'admin-example2'
const ME = 'admin-example'

const SCORED = {
  state: 'scored',
  forwardBleed: false,
  hallucination: false,
  hallucinationClaims: [],
}

const WIKI_HOST = 'https://attackontitan.fandom.com'

function wikiOf(pageTitle: string, revision: string | null = '4021') {
  const title = pageTitle.replaceAll(' ', '_')
  return {
    pageTitle,
    revisionRecorded: revision,
    revisionCurrent: '4188',
    recordedUrl:
      revision !== null ? `${WIKI_HOST}/index.php?oldid=${revision}` : null,
    currentUrl: `${WIKI_HOST}/wiki/${title}`,
  }
}

function wikiEvidence(pageTitle: string, text: string): MockFact['evidence'] {
  return {
    evidenceKind: 'wiki_lines',
    plotBasis: 'wiki',
    state: 'unchanged',
    preCorrection: false,
    lines: [{ line: 12, text }],
    wiki: wikiOf(pageTitle),
    enrichment: null,
  }
}

const NO_EVIDENCE: MockFact['evidence'] = {
  evidenceKind: 'none',
  plotBasis: null,
  state: 'unchanged',
  preCorrection: false,
  lines: null,
  wiki: null,
  enrichment: null,
}

function viewUse(
  boundary: number,
  lang: string,
  blockType: string,
  useKinds: string[],
  factPaths: string[],
  status = 'validated',
  adminEdited = false,
): MockUsageItem {
  return {
    viewKey: `${FACT_MOCK_ANIME_ID}:${boundary}:${lang}:${blockType}`,
    boundary,
    lang,
    blockType,
    status,
    adminEdited,
    useKinds,
    factPaths,
  }
}

/** 11·12화 두 언어 뷰 — 블록 뷰 고정물에 실제로 있는 경계다. */
function cardUses(blockType: string, factPath: string, boundaries = [11, 12]) {
  return boundaries.flatMap((boundary) => [
    viewUse(boundary, 'en', blockType, ['card'], [factPath]),
    viewUse(boundary, 'ko', blockType, ['card'], [factPath]),
  ])
}

const NO_USAGE = { items: [], unknownViews: [] }

type FactSeed = Partial<MockFact> &
  Pick<MockFact, 'block' | 'foldKey' | 'labelEn' | 'episode' | 'payload'>

function fact(seed: FactSeed): MockFact {
  return {
    canonicalFoldKey: seed.foldKey,
    labelKo: null,
    ordinal: 1,
    kind: 'new',
    lane: 'canon',
    fillerArcId: null,
    origin: {
      kind: 'extracted',
      version: 3,
      extractedAt: '2026-10-02T09:00:00Z',
    },
    risk: SCORED,
    readOnly: false,
    usage: NO_USAGE,
    evidence: wikiEvidence(seed.labelEn, `${seed.labelEn} appears.`),
    ...seed,
  }
}

const EREN = 'character-graph-characters-1'
const MIKASA = 'character-graph-characters-2'
const ARMIN = 'character-graph-characters-0'
const REINER = 'entity-reiner'
/** 글로서리에 등록 이름이 없는 인물 참조. */
const UNNAMED = 'entity-unregistered-9'

/** 엔티티 이름 — 대표 키와 참조 값을 등록 이름으로 푼다. */
export const ENTITY_NAMES: Record<string, { en: string; ko: string | null }> = {
  [EREN]: { en: 'Eren Yeager', ko: '엘런 예거' },
  [MIKASA]: { en: 'Mikasa Ackerman', ko: '미카사 아커만' },
  [ARMIN]: { en: 'Armin Arlert', ko: null },
  [REINER]: { en: 'Reiner Braun', ko: '라이너 브라운' },
}

function relation(
  characterEntityId: string,
  typeTag: string[],
  lineTag: string,
  description: string,
) {
  return { characterEntityId, description, typeTag, lineTag }
}

/** 인물 관계도 사실 — 인물 원소는 그 인물의 엔티티 참조(`entityId`)를 싣는다(저장 어휘). */
function character(
  entityId: string,
  fields: Record<string, unknown>,
  relations: ReturnType<typeof relation>[],
) {
  return {
    characters: [
      {
        entityId,
        alias: '',
        groupTag: ['Survey Corps'],
        description: '',
        subDescription: [],
        ...fields,
        relations,
      },
    ],
  }
}

function baseFacts(): MockFact[] {
  return [
    // 인물 관계도 Eren — 3화 새 정보 → 7화 강화(관계 셋) → 12화 강화.
    fact({
      block: 'character-graph',
      foldKey: EREN,
      labelEn: 'Eren Yeager',
      labelKo: '엘런 예거',
      episode: 3,
      kind: 'new',
      payload: character(
        EREN,
        {
          alias: 'Attack Titan',
          description: 'A boy who swore to wipe out the Titans.',
          subDescription: [{ title: 'Origin', content: 'Shiganshina' }],
        },
        [relation(MIKASA, ['family'], 'Affinity', 'Raised together.')],
      ),
      usage: {
        items: cardUses('character-graph', 'characters.1'),
        unknownViews: [],
      },
      evidence: wikiEvidence(
        'Eren Yeager',
        'Eren swears to kill every Titan after his mother dies.',
      ),
    }),
    fact({
      block: 'character-graph',
      foldKey: EREN,
      labelEn: 'Eren Yeager',
      labelKo: '엘런 예거',
      episode: 7,
      kind: 'strengthen',
      origin: {
        kind: 'corrected',
        version: 5,
        extractedAt: '2026-10-02T09:00:00Z',
      },
      payload: character(
        EREN,
        {
          alias: 'Attack Titan',
          description: 'Learns he can turn into a Titan.',
        },
        [
          relation(
            MIKASA,
            ['family', 'guardian'],
            'Affinity',
            'She protects him.',
          ),
          relation(
            REINER,
            ['colleague'],
            'Neutral',
            'Trains in the same squad.',
          ),
          relation(UNNAMED, ['other'], 'Mixed', 'An unnamed soldier.'),
        ],
      ),
      usage: {
        items: cardUses('character-graph', 'characters.1'),
        unknownViews: [],
      },
      evidence: {
        ...wikiEvidence('Eren Yeager', 'Eren emerges from the Titan body.'),
        preCorrection: true,
      },
    }),
    fact({
      block: 'character-graph',
      foldKey: EREN,
      labelEn: 'Eren Yeager',
      labelKo: '엘런 예거',
      episode: 12,
      kind: 'strengthen',
      payload: character(
        EREN,
        { description: 'Seals the breach with a boulder.' },
        [],
      ),
      usage: {
        items: cardUses('character-graph', 'characters.1', [12]),
        unknownViews: [
          { viewKey: '12:12:ko:season-summary', status: 'validated' },
          { viewKey: 'legacy-view#12', status: 'draft' },
        ],
      },
      evidence: {
        ...wikiEvidence('Eren Yeager', 'Eren carries the boulder.'),
        state: 'source_changed',
      },
    }),
    // 인물 관계도 Mikasa — 회차 사실 삭제가 대기 중이다. 근거는 바뀐 줄거리 판의 문장.
    fact({
      block: 'character-graph',
      foldKey: MIKASA,
      labelEn: 'Mikasa Ackerman',
      labelKo: '미카사 아커만',
      episode: 3,
      payload: character(MIKASA, { description: 'Eren’s adoptive sister.' }, [
        relation(EREN, ['family'], 'Affinity', 'Adoptive siblings.'),
      ]),
      usage: {
        items: cardUses('character-graph', 'characters.2'),
        unknownViews: [],
      },
      evidence: {
        evidenceKind: 'synopsis_sentences',
        plotBasis: 'subtitle',
        state: 'synopsis_replaced',
        preCorrection: false,
        lines: [{ line: 3, text: 'Mikasa pulls Eren away from the gate.' }],
        wiki: null,
        enrichment: null,
      },
    }),
    // 인물 관계도 Armin — 블록 뷰 카드에 출처가 아직 없다. 쓰임은 출처 기록 없는 뷰뿐이다.
    fact({
      block: 'character-graph',
      foldKey: ARMIN,
      labelEn: 'Armin Arlert',
      episode: 2,
      payload: character(ARMIN, { description: 'A strategist.' }, []),
      usage: {
        items: [],
        unknownViews: [
          { viewKey: '12:12:ko:character-graph', status: 'validated' },
          { viewKey: '12:11:en:character-graph', status: 'validated' },
        ],
      },
      evidence: {
        evidenceKind: 'wiki_lines',
        plotBasis: 'wiki',
        state: 'unrecorded_untrusted',
        preCorrection: false,
        lines: null,
        wiki: wikiOf('Armin Arlert', null),
        enrichment: null,
      },
    }),
    // 단서 — 미래 회차 누출 의심.
    fact({
      block: 'clue-board',
      foldKey: 'clue-board-clue-0',
      labelEn: 'The basement key',
      episode: 5,
      risk: { ...SCORED, forwardBleed: true },
      payload: {
        clue: [
          {
            title: 'The basement key',
            description: 'The basement holds the truth about the Titans.',
          },
        ],
      },
      usage: {
        items: cardUses('clue-board', 'clue.0', [11, 12]),
        unknownViews: [],
      },
    }),
    // 단서 — 블록 뷰 카드 출처와 값이 달라진 사실(블록 뷰 원천 사실 고치기가 404를 받는다).
    fact({
      block: 'clue-board',
      foldKey: STALE_SOURCE_FOLD_KEY,
      labelEn: 'The torn map',
      episode: 2,
      payload: {
        clue: [
          { title: 'The torn map', description: 'Rewritten after apply.' },
        ],
      },
      usage: {
        items: cardUses('clue-board', 'clue.1', [11, 12]),
        unknownViews: [],
      },
    }),
    // 단서 — 같은 회차에 같은 키 사실이 둘.
    ...[1, 2].map((ordinal) =>
      fact({
        block: 'clue-board',
        foldKey: AMBIGUOUS_SOURCE_FOLD_KEY,
        labelEn: 'The colossal footprint',
        episode: 3,
        ordinal,
        payload: {
          clue: [
            {
              title: 'The colossal footprint',
              description: `Footprint record ${ordinal}.`,
            },
          ],
        },
      }),
    ),
    // 세계관 메모 — 환각 의심(지적 둘: 글과 객체).
    fact({
      block: 'world-memo',
      foldKey: 'world-memo-worldMemo-0',
      labelEn: 'The three walls',
      episode: 4,
      risk: {
        ...SCORED,
        hallucination: true,
        hallucinationClaims: [
          'The walls were built by the first king.',
          { claim: 'Wall Sina is the oldest wall.', line: 4 },
        ],
      },
      payload: {
        worldMemo: [
          { title: 'The three walls', description: 'Maria, Rose and Sina.' },
        ],
      },
      usage: {
        items: cardUses('world-memo', 'worldMemo.0', [12]),
        unknownViews: [],
      },
    }),
    // 세계관 메모 — 채점 전 사실과 그 뒤 회차 사실. 대상 전체 삭제가 대기 중이다.
    fact({
      block: 'world-memo',
      foldKey: 'world-memo-worldMemo-1',
      labelEn: 'The Survey Corps',
      episode: 10,
      risk: { ...SCORED, state: 'not_scored' },
      payload: {
        worldMemo: [
          {
            title: 'The Survey Corps',
            description: 'Ventures beyond the walls.',
          },
        ],
      },
    }),
    fact({
      block: 'world-memo',
      foldKey: 'world-memo-worldMemo-1',
      labelEn: 'The Survey Corps',
      episode: 11,
      kind: 'strengthen',
      payload: {
        worldMemo: [
          { title: 'The Survey Corps', description: 'Loses half its members.' },
        ],
      },
    }),
    // 세계관 메모 — 채점 정보 없음.
    fact({
      block: 'world-memo',
      foldKey: 'world-memo-worldMemo-2',
      labelEn: 'Titan shifters',
      episode: 11,
      risk: { ...SCORED, state: 'unknown' },
      payload: {
        worldMemo: [
          { title: 'Titan shifters', description: 'Humans who become Titans.' },
        ],
      },
    }),
    // 전투 기록 — 채점 미완. 회차 사실을 지우면 뒤 교전 번호가 당겨질 수 있다.
    fact({
      block: 'battle-record',
      foldKey: 'battle-record-battle-0',
      labelEn: 'Battle of Trost',
      episode: 6,
      risk: { ...SCORED, state: 'scoring_incomplete' },
      payload: {
        note: 'First Titan-shifter battle.',
        battle: [
          {
            title: 'Battle of Trost',
            titleSub: 'Retaking the district',
            place: 'Trost District',
            cause: 'The Colossal Titan breaches the gate.',
            sidesLabel: 'Humanity vs Titans',
            sides: [
              {
                name: 'Garrison',
                forces: [{ role: 'Vanguard', members: ['Eren', 'Mikasa'] }],
              },
            ],
            result: 'The gate is sealed.',
            aftermath: ['Eren is detained.'],
            fought: true,
            concluded: false,
          },
        ],
      },
    }),
    // 전투 기록 — 다시 맞붙은 교전 키(`#`). 사실 목록에서 고치거나 지울 수 없다.
    fact({
      block: 'battle-record',
      foldKey: 'battle-record-battle-0#2',
      canonicalFoldKey: 'battle-record-battle-0#2',
      labelEn: 'Battle of Trost (rematch)',
      episode: 8,
      payload: {
        note: '',
        battle: [
          {
            title: 'Battle of Trost',
            titleSub: 'Second clash',
            place: 'Trost District',
            cause: 'Titans return.',
            sidesLabel: 'Humanity vs Titans',
            sides: [],
            result: 'Pushed back.',
            aftermath: [],
            fought: true,
            concluded: true,
          },
        ],
      },
    }),
    // 회차 요약 — 합쳐진 키(4화 대표 키 + 9화 다른 저장 키).
    fact({
      block: 'episode-summary',
      foldKey: 'episode-summary-summaryBase-1',
      labelEn: 'Missing chart',
      episode: 4,
      payload: {
        synopsisText: 'The crew loses the chart.',
        summaryBase: [
          { title: 'Missing chart', description: 'The chart vanished.' },
        ],
      },
      usage: {
        items: [
          ...cardUses('episode-summary', 'summaryBase.1', [11, 12]),
          viewUse(
            12,
            'ko',
            'season-summary',
            ['season_title'],
            ['synopsisText'],
          ),
        ],
        unknownViews: [],
      },
    }),
    fact({
      block: 'episode-summary',
      foldKey: 'episode-summary-summaryBase-1-alt',
      canonicalFoldKey: 'episode-summary-summaryBase-1',
      labelEn: 'Missing chart',
      episode: 9,
      kind: 'strengthen',
      payload: {
        synopsisText: 'A copy turns up.',
        summaryBase: [
          {
            title: 'Missing chart',
            description: 'Later the crew finds a copy.',
          },
        ],
      },
    }),
    // 최근 타임라인 — 압축 표에만 쓰였다. 근거는 바뀐 자막 줄거리(위키 없음).
    fact({
      block: 'timeline',
      foldKey: 'timeline-timeline-0',
      labelEn: 'The fall of Wall Maria',
      episode: 9,
      payload: {
        timeline: [
          {
            title: 'The fall of Wall Maria',
            description: 'The outer wall falls.',
          },
        ],
      },
      usage: {
        items: [viewUse(12, 'ko', 'timeline', ['compacted'], ['timeline.0'])],
        unknownViews: [],
      },
      evidence: {
        evidenceKind: 'synopsis_sentences',
        plotBasis: 'subtitle',
        state: 'source_changed',
        preCorrection: false,
        lines: null,
        wiki: null,
        enrichment: null,
      },
    }),
    // 삽입곡 — LLM 추출 곡(1화)과 같은 대상의 수집 곡(5화), 다른 수집 곡(2화). 수집 곡은 숨는다.
    fact({
      block: 'music-releases',
      foldKey: 'music-releases-music-0',
      labelEn: 'Guren no Yumiya',
      episode: 1,
      payload: {
        music: [
          {
            title: 'Guren no Yumiya',
            type: 'opening',
            artist: 'Linked Horizon',
          },
        ],
      },
    }),
    fact({
      block: 'music-releases',
      foldKey: 'music-releases-music-0',
      labelEn: 'Guren no Yumiya',
      episode: 5,
      kind: 'strengthen',
      origin: { kind: 'collected', version: 4, extractedAt: null },
      readOnly: true,
      payload: {
        music: [
          {
            title: 'Guren no Yumiya',
            type: 'opening',
            artist: 'Linked Horizon',
            lastEpisode: 13,
          },
        ],
      },
    }),
    fact({
      block: 'music-releases',
      foldKey: 'music-releases-music-1',
      labelEn: 'Utsukushiki Zankoku na Sekai',
      episode: 2,
      origin: { kind: 'collected', version: 4, extractedAt: null },
      readOnly: true,
      payload: {
        music: [
          {
            title: 'Utsukushiki Zankoku na Sekai',
            type: 'ending',
            artist: 'Yoko Hikasa',
            lastEpisode: 13,
          },
        ],
      },
    }),
    // 능력 표 — 자막 보강 사실(자동·수동), 사용자 참조는 등록 이름으로 풀린다.
    fact({
      block: 'ability-table',
      foldKey: 'ability-table-rows-0',
      labelEn: 'Titan transformation',
      episode: 1,
      origin: {
        kind: 'enriched-auto',
        version: 2,
        extractedAt: '2026-10-02T09:00:00Z',
      },
      payload: {
        rows: [
          {
            userEntityId: EREN,
            ability: 'Titan transformation',
            description: 'Turns into a fifteen-meter Titan.',
          },
        ],
      },
      evidence: {
        evidenceKind: 'enrichment',
        plotBasis: 'subtitle',
        state: 'unchanged',
        preCorrection: false,
        lines: null,
        wiki: null,
        enrichment: {
          candidateContent: 'Eren transforms after biting his hand.',
          refFacts: [
            { content: 'Eren bites his hand.' },
            { anchor: 'ep1-line-40' },
          ],
        },
      },
    }),
    fact({
      block: 'ability-table',
      foldKey: 'ability-table-rows-1',
      labelEn: 'Hardening',
      episode: 2,
      origin: {
        kind: 'enriched-manual',
        version: 2,
        extractedAt: '2026-10-02T09:00:00Z',
      },
      payload: {
        rows: [
          {
            userEntityId: UNNAMED,
            ability: 'Hardening',
            description: 'Hardens the skin.',
          },
        ],
      },
      evidence: {
        evidenceKind: 'enrichment',
        plotBasis: 'subtitle',
        state: 'source_changed',
        preCorrection: false,
        lines: null,
        wiki: null,
        enrichment: {
          candidateContent: 'The armored Titan’s skin hardens.',
          refFacts: [],
        },
      },
    }),
    // 추리 보드 — 근거 기록 없음, 쓰인 뷰 없음.
    fact({
      block: 'deduction-board',
      foldKey: 'deduction-board-suspect-0',
      labelEn: 'The traitor',
      episode: 1,
      payload: {
        scope: 'The traitor',
        columns: {
          fact: [{ title: 'Someone opened the gate', detail: '' }],
          evidence: [{ title: 'The bolt was cut', detail: 'Clean cut.' }],
          suspicion: [{ title: 'An insider', detail: '' }],
        },
      },
      evidence: NO_EVIDENCE,
    }),
  ]
}

/** 2쪽이 되도록 채우는 대상 — 단서 블록, 위험 없음, 쓰인 뷰 없음. */
function fillerFacts(): MockFact[] {
  return Array.from({ length: 35 }, (_, index) =>
    fact({
      block: 'clue-board',
      foldKey: `clue-board-extra-${String(index + 1).padStart(2, '0')}`,
      labelEn: `Extra clue ${index + 1}`,
      episode: (index % 12) + 1,
      payload: {
        clue: [
          {
            title: `Extra clue ${index + 1}`,
            description: `Filler clue number ${index + 1}.`,
          },
        ],
      },
    }),
  )
}

/** 성능 확인용 — 대상 400개, 대상마다 회차 사실 3~4개(약 1,500). */
function loadFacts(): MockFact[] {
  const blocks = ['character-graph', 'clue-board', 'world-memo', 'timeline']
  return Array.from({ length: 400 }, (_, subjectIndex) => {
    const block = blocks[subjectIndex % blocks.length]
    const foldKey = `${block}-load-${subjectIndex}`
    const factCount = subjectIndex % 4 === 0 ? 3 : 4
    return Array.from({ length: factCount }, (_, factIndex) =>
      fact({
        block,
        foldKey,
        labelEn: `Load subject ${subjectIndex + 1}`,
        episode: 1 + factIndex * 6 + (subjectIndex % 6),
        kind: factIndex === 0 ? 'new' : 'strengthen',
        risk:
          subjectIndex % 25 === 0 ? { ...SCORED, forwardBleed: true } : SCORED,
        payload:
          block === 'character-graph'
            ? character(
                foldKey,
                { description: `Subject ${subjectIndex} detail.` },
                [
                  relation(EREN, ['friend'], 'Affinity', 'Friends.'),
                  relation(MIKASA, ['colleague'], 'Neutral', 'Squadmates.'),
                ],
              )
            : {
                [block === 'clue-board'
                  ? 'clue'
                  : block === 'world-memo'
                    ? 'worldMemo'
                    : 'timeline']: [
                  {
                    title: `Load item ${subjectIndex}`,
                    description: `Episode ${factIndex} detail for subject ${subjectIndex}.`,
                  },
                ],
              },
      }),
    )
  }).flat()
}

export function createMockFacts(): Map<number, MockFact[]> {
  return new Map([
    [FACT_MOCK_ANIME_ID, [...baseFacts(), ...fillerFacts()]],
    [FACT_LOAD_ANIME_ID, loadFacts()],
  ])
}

export function createMockFactCommands(): Map<number, MockFactCommand[]> {
  return new Map([
    [
      FACT_MOCK_ANIME_ID,
      [
        {
          commandId: 'fact-cmd-1',
          block: 'character-graph',
          foldKey: EREN,
          episode: 7,
          factPath: 'characters.0.relations.1',
          action: 'correct',
          correctedFields: { lineTag: 'Hostility' },
          itemDigest: null,
          actorName: OTHER_ADMIN,
          createdAt: '2026-10-19T09:00:00Z',
          digestFailure: null,
          boundary: 7,
        },
        {
          commandId: 'fact-cmd-2',
          block: 'character-graph',
          foldKey: EREN,
          episode: 7,
          factPath: 'characters.0.relations.2',
          action: 'correct',
          correctedFields: { description: 'A nameless recruit.' },
          itemDigest: null,
          actorName: ME,
          createdAt: '2026-10-18T09:00:00Z',
          digestFailure: {
            kind: 'CorrectionItemStale',
            failedAt: '2026-10-19T03:00:00Z',
          },
          boundary: 7,
        },
        {
          commandId: 'fact-cmd-3',
          block: 'character-graph',
          foldKey: MIKASA,
          episode: 3,
          factPath: null,
          action: 'remove',
          correctedFields: null,
          itemDigest: null,
          actorName: OTHER_ADMIN,
          createdAt: '2026-10-19T10:00:00Z',
          digestFailure: null,
          boundary: 3,
        },
        {
          commandId: 'fact-cmd-4',
          block: 'world-memo',
          foldKey: 'world-memo-worldMemo-1',
          episode: null,
          factPath: null,
          action: 'remove',
          correctedFields: null,
          itemDigest: null,
          actorName: ME,
          createdAt: '2026-10-19T11:00:00Z',
          digestFailure: null,
          boundary: 12,
        },
      ],
    ],
  ])
}

/** 다시 만들어질 뷰 — 작품 12만 기록이 있다. 나머지 작품은 0. */
export const MOCK_REBUILD_PENDING = {
  total: 5,
  approved: 2,
  published: 1,
  hidden: 0,
  other: 2,
  adminEdited: 1,
  latestRecordedAt: '2026-10-19T08:00:00Z',
}

/**
 * 필드 규칙 행 — 파이프라인 마이그레이션 0201의 생성 구간(`render_seed_sql` 출력)을 그대로 옮긴 것이다.
 * 열 순서: 블록 · 항목 경로 · 필드 · 값 종류 · 허용 값 · 허용 값 이름표 · 빈 값 허용 · 하한 · 상한 · 주제어 ·
 * 이름표 · 정렬 순. 규칙이 바뀌면 손으로 고치지 말고 그 생성 구간에서 다시 옮긴다.
 */
type RuleRow = [
  string,
  string,
  string,
  string,
  string[],
  string[],
  boolean,
  number | null,
  number | null,
  boolean,
  string | null,
  number,
]

// 한 행 = 생성 구간의 한 줄 — 대조하기 쉽게 줄을 접지 않는다.
// prettier-ignore
const RULE_ROWS: RuleRow[] = [
  ['episode-summary', '', 'synopsisText', 'text', [], [], false, null, null, false, '줄거리', 1],
  ['episode-summary', '', 'summaryBase', 'item_array', [], [], false, 1, null, false, '요약 카드', 2],
  ['episode-summary', 'summaryBase', 'title', 'text', [], [], false, null, null, false, '제목', 3],
  ['episode-summary', 'summaryBase', 'description', 'text', [], [], false, null, null, false, '설명', 4],
  ['character-graph', '', 'characters', 'item_array', [], [], false, 1, 1, false, '인물', 1],
  ['character-graph', 'characters', 'entityId', 'ref', [], [], false, null, null, false, null, 2],
  ['character-graph', 'characters', 'alias', 'text', [], [], false, null, null, false, '별칭', 3],
  ['character-graph', 'characters', 'groupTag', 'text_list', [], [], true, null, null, false, '소속', 4],
  ['character-graph', 'characters', 'description', 'text', [], [], false, null, null, false, '설명', 5],
  ['character-graph', 'characters', 'subDescription', 'item_array', [], [], false, null, null, false, '세부 항목', 6],
  ['character-graph', 'characters.subDescription', 'title', 'text', [], [], false, null, null, false, '제목', 7],
  ['character-graph', 'characters.subDescription', 'content', 'text', [], [], false, null, null, false, '내용', 8],
  ['character-graph', 'characters', 'relations', 'item_array', [], [], false, null, null, false, '관계', 9],
  ['character-graph', 'characters.relations', 'characterEntityId', 'ref', [], [], false, null, null, false, '상대 인물', 10],
  ['character-graph', 'characters.relations', 'description', 'text', [], [], false, null, null, false, '관계 설명', 11],
  ['character-graph', 'characters.relations', 'typeTag', 'closed_many', ['family', 'friend', 'mentor', 'colleague', 'hierarchy', 'pact', 'guardian', 'other'], ['가족', '친구', '사제', '동료', '상하', '계약', '보호', '기타'], false, 1, null, false, '관계 종류', 12],
  ['character-graph', 'characters.relations', 'lineTag', 'closed_one', ['Affinity', 'Hostility', 'Neutral', 'Mixed'], ['호감', '적대', '중립', '복합'], false, null, null, false, '감정', 13],
  ['clue-board', '', 'clue', 'item_array', [], [], false, 1, null, false, '단서', 1],
  ['clue-board', 'clue', 'title', 'text', [], [], false, null, null, true, '제목', 2],
  ['clue-board', 'clue', 'description', 'text', [], [], false, null, null, false, '설명', 3],
  ['timeline', '', 'timeline', 'item_array', [], [], false, 1, null, false, '사건', 1],
  ['timeline', 'timeline', 'title', 'text', [], [], false, null, null, true, '제목', 2],
  ['timeline', 'timeline', 'description', 'text', [], [], false, null, null, false, '설명', 3],
  ['music-releases', '', 'music', 'item_array', [], [], false, 1, 1, false, '곡', 1],
  ['music-releases', 'music', 'title', 'text', [], [], false, null, null, true, '곡명', 2],
  ['music-releases', 'music', 'type', 'text', [], [], false, null, null, false, '종류', 3],
  ['music-releases', 'music', 'artist', 'text', [], [], true, null, null, false, '가수', 4],
  ['music-releases', 'music', 'lastEpisode', 'code_owned', [], [], false, null, null, false, null, 5],
  ['world-memo', '', 'worldMemo', 'item_array', [], [], false, 1, null, false, '설정', 1],
  ['world-memo', 'worldMemo', 'title', 'text', [], [], false, null, null, true, '제목', 2],
  ['world-memo', 'worldMemo', 'description', 'text', [], [], false, null, null, false, '설명', 3],
  ['battle-record', '', 'note', 'text', [], [], false, null, null, false, '비고', 1],
  ['battle-record', '', 'battle', 'item_array', [], [], false, 1, null, false, '전투', 2],
  ['battle-record', 'battle', 'title', 'text', [], [], false, null, null, false, '이름', 3],
  ['battle-record', 'battle', 'titleSub', 'text', [], [], false, null, null, false, '부제', 4],
  ['battle-record', 'battle', 'place', 'text', [], [], false, null, null, false, '장소', 5],
  ['battle-record', 'battle', 'cause', 'text', [], [], false, null, null, false, '원인', 6],
  ['battle-record', 'battle', 'sidesLabel', 'text', [], [], false, null, null, false, '진영 표기', 7],
  ['battle-record', 'battle', 'sides', 'item_array', [], [], false, null, null, false, '진영', 8],
  ['battle-record', 'battle.sides', 'name', 'text', [], [], false, null, null, false, '진영 이름', 9],
  ['battle-record', 'battle.sides', 'forces', 'item_array', [], [], false, null, null, false, '병력', 10],
  ['battle-record', 'battle.sides.forces', 'role', 'text', [], [], false, null, null, false, '역할', 11],
  ['battle-record', 'battle.sides.forces', 'members', 'text_list', [], [], true, null, null, false, '구성원', 12],
  ['battle-record', 'battle', 'result', 'text', [], [], false, null, null, false, '결과', 13],
  ['battle-record', 'battle', 'aftermath', 'text_list', [], [], true, null, null, false, '여파', 14],
  ['battle-record', 'battle', 'fought', 'flag', [], [], false, null, null, false, '교전 있음', 15],
  ['battle-record', 'battle', 'concluded', 'flag', [], [], false, null, null, false, '이 회차에 끝남', 16],
  ['deduction-board', '', 'scope', 'text', [], [], false, null, null, true, '대상', 1],
  ['deduction-board', 'columns', 'fact', 'item_array', [], [], false, null, null, false, '사실', 2],
  ['deduction-board', 'columns.fact', 'title', 'text', [], [], false, null, null, false, '제목', 3],
  ['deduction-board', 'columns.fact', 'detail', 'text', [], [], true, null, null, false, '세부', 4],
  ['deduction-board', 'columns', 'evidence', 'item_array', [], [], false, null, null, false, '근거', 5],
  ['deduction-board', 'columns.evidence', 'title', 'text', [], [], false, null, null, false, '제목', 6],
  ['deduction-board', 'columns.evidence', 'detail', 'text', [], [], true, null, null, false, '세부', 7],
  ['deduction-board', 'columns', 'inference', 'item_array', [], [], false, null, null, false, '추론', 8],
  ['deduction-board', 'columns.inference', 'title', 'text', [], [], false, null, null, false, '제목', 9],
  ['deduction-board', 'columns.inference', 'detail', 'text', [], [], true, null, null, false, '세부', 10],
  ['deduction-board', 'columns', 'suspicion', 'item_array', [], [], false, null, null, false, '의심', 11],
  ['deduction-board', 'columns.suspicion', 'title', 'text', [], [], false, null, null, false, '제목', 12],
  ['deduction-board', 'columns.suspicion', 'detail', 'text', [], [], true, null, null, false, '세부', 13],
  ['ability-table', '', 'rows', 'item_array', [], [], false, 1, null, false, '능력 행', 1],
  ['ability-table', 'rows', 'userEntityId', 'ref', [], [], false, null, null, false, '사용자', 2],
  ['ability-table', 'rows', 'ability', 'text', [], [], false, null, null, false, '능력', 3],
  ['ability-table', 'rows', 'description', 'text', [], [], false, null, null, false, '설명', 4],
]

const EDITABLE_KINDS = [
  'text',
  'text_list',
  'closed_one',
  'closed_many',
  'flag',
]

/** 필드 규칙 응답 — 블록 순서·정렬 순(계약 뷰의 `editable`은 값 종류로 계산한다). */
export const FACT_FIELD_RULES: FactFieldRules = {
  blocks: [...new Set(RULE_ROWS.map((row) => row[0]))].map((blockType) => ({
    blockType,
    fields: RULE_ROWS.filter((row) => row[0] === blockType)
      .sort((a, b) => a[11] - b[11])
      .map(
        ([
          ,
          itemPath,
          field,
          valueKind,
          values,
          labels,
          allowEmpty,
          minItems,
          maxItems,
          topic,
          labelKo,
        ]) => ({
          itemPath,
          field,
          valueKind,
          editable: EDITABLE_KINDS.includes(valueKind),
          allowedValues: values.map((value, index) => ({
            value,
            labelKo: labels[index] ?? null,
          })),
          allowEmpty,
          minItems,
          maxItems,
          topic,
          labelKo,
        }),
      ),
  })),
}

/** 필수 블록 — 회차마다 늘 나와야 해서 원천 사실이 0이 되면 경고한다. */
export const REQUIRED_FACT_BLOCKS = [
  'episode-summary',
  'character-graph',
  'timeline',
]
