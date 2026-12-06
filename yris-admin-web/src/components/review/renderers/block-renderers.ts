import type { RelationLine } from './force-graph'
import type {
  BlockRenderer,
  PreviewCard,
  PreviewGraphEdge,
  PreviewLegendGroup,
  PreviewModel,
  PreviewSide,
} from './model'
import {
  asArray,
  asRecord,
  mapCards,
  text,
  textList,
  viewBodyOf,
} from './model'

/**
 * 블록 종류 → 렌더 함수 맵(계약 10종 등록).
 *
 * 입력은 계약 봉투의 캐논 레인 본문이고, 출력은 머리·리드·카드 배치다. 아는 10종 밖 블록은
 * 슬러그 라벨 + 원본 JSON으로 서고(열거값 내성), 블록 하나가 통째로 렌더에 실패해도 같은
 * 폴백으로 내려앉는다.
 *
 * 카드 자리(`viewPath`)는 계약과 같이 **본문 기준**으로 만든다 — 봉투의 `view` 접두어를 붙이지
 * 않는다(`battle.0`). 계약 뷰가 그 표기로 지목 행을 내므로 접두어가 붙는 순간 한 카드도 짝이
 * 맞지 않는다. 계약 값에서 온 리드·캡션은 본문 최상위 자리(빈 문자열)를 들고, 화면 문구로 굳힌
 * 캡션은 자리가 없다.
 */

/** `S2 · 12화까지`처럼 지금 경계를 밝히는 머리 칩. */
function boundaryBadge(body: Record<string, unknown>, suffix: string) {
  return `S${text(body.seasonId)} · ${text(body.episodeAbsolute)}화${suffix}`
}

const renderEpisodeSummary: BlockRenderer = (view) => {
  const body = asRecord(view)
  return {
    overline: 'EPISODE SUMMARY',
    title: '이번 회차 요약',
    badge: `${text(body.epNum)}화`,
    lead: {
      text: text(body.synopsisText),
      viewPath: '',
      field: 'synopsisText',
    },
    layout: 'beats',
    cards: mapCards(asArray(body.summaryBase), 'summaryBase', (item) => {
      const card = asRecord(item)
      return { title: text(card.title), body: text(card.description) }
    }),
  }
}

/** 인물의 부가 설명 — 그래프 상세와 지목 카드가 같은 값을 쓴다. */
function subDescriptionOf(value: unknown) {
  return asArray(value ?? []).map((entry) => {
    const detail = asRecord(entry)
    return { label: text(detail.title), value: text(detail.content) }
  })
}

const RELATION_LINES: RelationLine[] = ['solid', 'zigzag', 'dashed', 'dotted']

/** 계약이 준 선 종류를 화면이 아는 넷 중 하나로 좁힌다 — 모르는 값은 실선으로 눕는다. */
function relationLineOf(value: unknown): RelationLine {
  const name = text(value)
  return RELATION_LINES.find((line) => line === name) ?? 'solid'
}

const renderCharacterGraph: BlockRenderer = (view) => {
  const body = asRecord(view)
  const people = asArray(body.characters)
  const names = new Set(
    people.map((person) => {
      try {
        return text(asRecord(person).name)
      } catch {
        return ''
      }
    }),
  )
  const relationTypes = asArray(body.relationType).map((entry) =>
    asRecord(entry),
  )
  const relationLines = asArray(body.relationLine).map((entry) =>
    asRecord(entry),
  )
  const edges: PreviewGraphEdge[] = people.flatMap((person) => {
    try {
      const from = asRecord(person)
      return asArray(from.relations ?? []).flatMap<PreviewGraphEdge>(
        (entry, index) => {
          const relation = asRecord(entry)
          const to = text(relation.characterName)
          // 계약이 아직 세우지 않은 인물로 가는 선은 그리지 않는다.
          if (!names.has(to)) return []
          const tags = textList(relation.tag)
          const type = relationTypes.find((candidate) =>
            tags.includes(text(candidate.name)),
          )
          const emotion = relationLines.find((candidate) =>
            tags.includes(text(candidate.name)),
          )
          return [
            {
              id: `${text(from.name)}->${to}:${index}`,
              from: text(from.name),
              to,
              description: text(relation.description),
              tags,
              color: text(type?.color) || text(from.color) || '#64748b',
              line: relationLineOf(emotion?.type),
              emotion: text(emotion?.name) || tags.at(-1) || '중립',
              relationType: text(type?.name) || tags[0] || '관계',
            },
          ]
        },
      )
    } catch {
      // 인물 하나가 계약과 어긋나도 나머지 관계선은 그대로 그린다.
      return []
    }
  })
  const legend: PreviewLegendGroup[] = [
    {
      label: '관계 유형',
      entries: relationTypes.map((entry) => ({
        label: text(entry.name),
        color: text(entry.color) || undefined,
      })),
    },
    {
      label: '감정 선',
      entries: relationLines.map((entry) => ({
        label: text(entry.name),
        line: relationLineOf(entry.type),
      })),
    },
  ].filter((group) => group.entries.length > 0)

  return {
    overline: 'CHARACTER GRAPH',
    title: '인물 관계도',
    badge: boundaryBadge(body, ' 기준'),
    caption: {
      text: '인물을 누르면 방향 관계가, 선을 누르면 두 사람 사이의 양방향 관계가 펼쳐집니다.',
    },
    layout: 'people',
    graph: {
      nodes: people.flatMap((person) => {
        try {
          const node = asRecord(person)
          return [
            {
              name: text(node.name),
              alias: text(node.alias),
              color: text(node.color) || '#64748b',
              imageUrl: text(node.image) || undefined,
              x: typeof node.x === 'number' ? node.x : undefined,
              y: typeof node.y === 'number' ? node.y : undefined,
              description: text(node.description),
              tags: textList(node.groupTag),
              details: subDescriptionOf(node.subDescription),
            },
          ]
        } catch {
          return []
        }
      }),
      edges,
      isImageMode: text(body.imageMode) === 'image',
    },
    legend,
    cards: mapCards(people, 'characters', (item) => {
      const card = asRecord(item)
      return {
        title: text(card.name),
        chip: text(card.alias),
        accent: text(card.color) || undefined,
        tags: textList(card.groupTag),
        body: text(card.description),
        fields: subDescriptionOf(card.subDescription),
      }
    }),
  }
}

const renderSeasonSummary: BlockRenderer = (view) => ({
  overline: 'SEASON SUMMARY',
  title: '시즌별 요약',
  caption: { text: '지금까지 지나온 구간을 한 장씩 되짚습니다.' },
  layout: 'grid-outline',
  cards: mapCards(asArray(asRecord(view).season), 'season', (item) => {
    const card = asRecord(item)
    return {
      eyebrow: `SEASON ${text(card.seasonNum)}`,
      title: text(card.summaryTitle),
      chip: `${text(card.startEpNum)} – ${text(card.endEpNum)}화`,
      body: text(card.summaryDescription),
    }
  }),
})

const renderClueBoard: BlockRenderer = (view) => {
  const body = asRecord(view)
  return {
    overline: 'CLUE BOARD',
    title: '단서 정리',
    badge: boundaryBadge(body, '까지'),
    caption: { text: '지금까지 공개된 떡밥만 모읍니다.' },
    layout: 'grid-outline',
    cards: mapCards(asArray(body.clue), 'clue', (item) => {
      const card = asRecord(item)
      return {
        title: text(card.title),
        chip: `S${text(card.seasonNumber)} · ${text(card.episodeNumber)}화`,
        body: text(card.description),
      }
    }),
  }
}

const renderTimeline: BlockRenderer = (view) => {
  const body = asRecord(view)
  return {
    overline: 'RECENT TIMELINE',
    title: '최근 타임라인',
    badge: boundaryBadge(body, '까지'),
    caption: { text: '최근 사건이 어떤 순서로 이어졌는지 훑습니다.' },
    layout: 'timeline',
    cards: mapCards(asArray(body.timeline), 'timeline', (item) => {
      const card = asRecord(item)
      return {
        title: text(card.title),
        chip: `S${text(card.seasonNumber)} · ${text(card.episodeNumber)}화`,
        body: text(card.description),
        isCurrent: text(card.episodeNumber) === text(body.episodeId),
      }
    }),
  }
}

const renderMusicReleases: BlockRenderer = (view) => {
  const body = asRecord(view)
  return {
    overline: 'MUSIC RELEASES',
    title: '삽입곡 정리',
    badge: boundaryBadge(body, '까지'),
    layout: 'music',
    cards: mapCards(asArray(body.music), 'music', (item) => {
      const card = asRecord(item)
      return {
        title: text(card.title),
        chip: text(card.type),
        // 주소 문자열은 화면에 세우지 않는다 — 사용자 화면과 같이 누를 수 있는 단추로만 선다.
        links: [
          { label: 'YouTube', href: text(card.youtubeLink) },
          { label: 'Spotify', href: text(card.spotifyLink) },
        ],
      }
    }),
  }
}

const renderWorldMemo: BlockRenderer = (view) => {
  const body = asRecord(view)
  return {
    overline: 'WORLD MEMO',
    title: '세계관 메모',
    badge: boundaryBadge(body, '까지'),
    layout: 'grid-filled',
    cards: mapCards(asArray(body.worldMemo), 'worldMemo', (item) => {
      const card = asRecord(item)
      return { title: text(card.title), body: text(card.description) }
    }),
  }
}

/** 전투 기록의 안내 문장 — 계약이 `note`를 비워 보내면 이 문구가 대신 선다(사용자 화면과 동일). */
const BATTLE_NOTE_FALLBACK =
  '본 회차까지 시작된 전투를 기록 형식으로 정리합니다. 결과·영향은 전투가 끝난 뒤 공개됩니다.'

/** 끝나지 않은 전투의 결과 자리 — 값이 비었다는 사실 자체를 문구로 세운다. */
const BATTLE_PENDING_RESULT =
  '아직 진행 중입니다 — 전투가 끝난 회차에 공개됩니다.'

function sidesOf(value: unknown): PreviewSide[] {
  return asArray(value ?? []).map((entry) => {
    const side = asRecord(entry)
    return {
      name: text(side.name),
      forces: asArray(side.forces ?? []).map((forceEntry) => {
        const force = asRecord(forceEntry)
        return {
          role: text(force.role),
          members: textList(force.members).join(' · '),
        }
      }),
    }
  })
}

const renderBattleRecord: BlockRenderer = (view) => {
  const body = asRecord(view)
  return {
    overline: 'BATTLE RECORD',
    title: '전투 기록',
    caption: {
      text: text(body.note) || BATTLE_NOTE_FALLBACK,
      viewPath: '',
      field: 'note',
    },
    layout: 'battle',
    cards: mapCards(asArray(body.battle), 'battle', (item) => {
      const card = asRecord(item)
      const isOpen = card.endEp === null || card.endEp === undefined
      const aftermath = textList(card.aftermath)
      return {
        title: text(card.title),
        chip: isOpen
          ? `${text(card.startEp)}화 →`
          : `${text(card.startEp)} – ${text(card.endEp)}화`,
        eyebrow: text(card.titleSub),
        state: { label: isOpen ? '진행 중' : '종료', isOpen },
        fields: [
          { label: '장소', value: text(card.place) },
          { label: '발단', value: text(card.cause) },
          {
            label: text(card.sidesLabel) || '교전 세력',
            sides: sidesOf(card.sides),
          },
          isOpen
            ? { label: '결과', value: BATTLE_PENDING_RESULT, isPending: true }
            : { label: '결과', value: text(card.result) },
          // 진행 중인 교전은 영향 자리를 아예 세우지 않는다 — 끝나야 나오는 값이다.
          ...(isOpen || aftermath.length === 0
            ? []
            : [{ label: '영향', chips: aftermath }]),
        ],
      }
    }),
  }
}

/** 증거/추론 보드는 네 열이 고정이다. */
const DEDUCTION_COLUMNS: [string, string][] = [
  ['fact', '사실'],
  ['evidence', '증거'],
  ['inference', '추론'],
  ['suspicion', '의심'],
]

const renderDeductionBoard: BlockRenderer = (view) => {
  const body = asRecord(view)
  const columns = asRecord(body.columns)
  const scopeKind = text(body.scopeKind)
  const sub = text(body.sub)
  return {
    overline: 'DEDUCTION BOARD',
    title: text(body.title) || '증거/추론 보드',
    badge:
      (scopeKind ? `이번 편 · ${scopeKind}` : text(body.scope)) || undefined,
    caption: sub ? { text: sub, viewPath: '', field: 'sub' } : undefined,
    layout: 'columns',
    cards: [],
    columns: DEDUCTION_COLUMNS.map(([key, label]) => ({
      key,
      label,
      cards: mapCards(asArray(columns[key] ?? []), `columns.${key}`, (item) => {
        const card = asRecord(item)
        return { title: text(card.title), body: text(card.detail) }
      }),
    })),
  }
}

const renderAbilityTable: BlockRenderer = (view, lang) => {
  const body = asRecord(view)
  return {
    overline: 'ABILITY TABLE',
    title: '능력 정리',
    badge: text(body.rangeLabel) || undefined,
    caption: text(body.caption)
      ? { text: text(body.caption), viewPath: '', field: 'caption' }
      : undefined,
    layout: 'table',
    tableHeaders:
      lang === 'en'
        ? ['User', 'Ability', 'Description']
        : ['사용자', '능력', '설명'],
    cards: mapCards(asArray(body.rows), 'rows', (item) => {
      const card = asRecord(item)
      return {
        title: text(card.ability),
        cells: [text(card.user), text(card.ability), text(card.description)],
      }
    }),
  }
}

const BLOCK_RENDERERS: Record<string, BlockRenderer> = {
  'episode-summary': renderEpisodeSummary,
  'character-graph': renderCharacterGraph,
  'season-summary': renderSeasonSummary,
  'clue-board': renderClueBoard,
  timeline: renderTimeline,
  'music-releases': renderMusicReleases,
  'world-memo': renderWorldMemo,
  'battle-record': renderBattleRecord,
  'deduction-board': renderDeductionBoard,
  'ability-table': renderAbilityTable,
}

/** 카드 배치를 세우지 못한 블록의 자리 — 호출부가 원본 JSON을 그대로 세운다. */
function fallbackModel(blockType: string): PreviewModel {
  return {
    slug: blockType,
    isFallback: true,
    overline: blockType.toUpperCase(),
    title: blockType,
    layout: 'beats',
    cards: [],
  }
}

/**
 * 프리뷰 모델을 만든다. 아는 블록이 아니거나 본문이 계약과 어긋나면 카드 없이 슬러그만 서고,
 * 호출부가 원본 JSON을 그대로 세운다.
 */
export function buildPreviewModel(
  blockType: string,
  payload: unknown,
  lang = 'ko',
): PreviewModel {
  const renderer = BLOCK_RENDERERS[blockType]
  if (!renderer) {
    return fallbackModel(blockType)
  }
  try {
    return {
      slug: blockType,
      isFallback: false,
      ...renderer(viewBodyOf(payload), lang),
    }
  } catch {
    return fallbackModel(blockType)
  }
}

/** 등록된 블록 종류 — 렌더러 맵이 계약 10종을 덮고 있는지 테스트가 이 목록으로 확인한다. */
export function registeredBlockTypes() {
  return Object.keys(BLOCK_RENDERERS)
}

/** 카드가 실제로 그릴 값을 들고 있는지 — 열 배치는 카드가 열 안에 들어 있다. */
export function previewCardsOf(model: PreviewModel): PreviewCard[] {
  return model.columns
    ? [...model.cards, ...model.columns.flatMap((column) => column.cards)]
    : model.cards
}
