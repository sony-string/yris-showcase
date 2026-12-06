// yris-core-web v0.4.5 src/schemas/blocks/index.ts 사본 — 사용자 웹이 블록을 숨기는지 적재 전에 가려내는 검증 전용이다.
// 렌더러 타입이 묶인 `guide-blocks.ts`와 별개이고, 바꾸려면 원본과 함께 바꾼다(아래는 원본 그대로).

// 블록 view의 JSON Schema 정본은 `yris-guide-generator/contracts/fe-view/`다. 아래 10종은 그 정본의
// 1:1 strict 수기 번역이다(D-36 code-first · 수기 Zod) — 계약이 `additionalProperties: false`라 미지
// 키는 계약 위반이고, 파싱 실패는 블록 숨김(덜 보여주기)으로 떨어진다. 계약이 바뀌면 여기와
// `mocks/block-views.ts`(계약 samples 사본)를 같이 고친다 — 드리프트 테스트가 먼저 깨진다.
import { z } from 'zod'

const positiveInt = z.number().int().positive()

/** 제목 + 본문 한 쌍 — 요약 비트·세계관 메모가 같은 모양이다. */
const titledItemSchema = z.strictObject({
  title: z.string(),
  description: z.string(),
})

/** 회차 좌표가 붙는 프로즈 항목(단서·타임라인) — 압축 카드는 덮는 구간의 대표 회차를 싣는다. */
const episodeStampedItemSchema = z.strictObject({
  title: z.string(),
  seasonNumber: positiveInt,
  episodeNumber: positiveInt,
  description: z.string(),
})

/** 뷰가 만들어진 경계 회차 — `episodeAbsolute`는 시즌을 넘는 통산 번호(파이프라인 스탬프). */
const boundaryShape = {
  seasonId: positiveInt,
  episodeId: positiveInt,
  episodeAbsolute: positiveInt,
}

/**
 * 블록 01 — 회차별 요약: 시놉시스 + 전개 비트. 비트가 비면 상류 결손이다(계약 `minItems: 1`).
 */
export const episodeSummarySchema = z.strictObject({
  epNum: positiveInt,
  epTitle: z.string(),
  synopsisText: z.string(),
  summaryBase: z.array(titledItemSchema).min(1),
})

/** 관계선 축(감정)의 의미 키 — 뷰 언어를 따라 ko 4종 또는 en 4종이 온다. */
export const RELATION_EMOTIONS = [
  '호감',
  '적대',
  '중립',
  '복합',
  'Affinity',
  'Hostility',
  'Neutral',
  'Mixed',
] as const

const hexColorSchema = z.string().startsWith('#')
const unitIntervalSchema = z.number().min(0).max(1)

/**
 * 블록 02 — 인물 관계도: 인물 배열과, 인물마다 실린 방향 간선(`relations`). 렌더러와 함께
 * FDH-119 소유.
 *
 * `image`는 화면이 그릴 주소다 — 계약의 저장값은 S3 객체 키이고, 그 키를 절대 URL로 바꾸는 주체는
 * 서빙 계층이다. 여기서 URL 형식을 강제하지 않는 이유는 변환이 빠진 값 하나로 관계도 전체를
 * 숨기지 않기 위해서다(그릴 수 없는 값은 렌더러가 그 인물만 이름칩으로 내린다).
 *
 * 간선 `tag`의 「감정 키 정확히 하나」(계약 `contains`)는 여기서 다시 검사하지 않는다 — 파이프라인이
 * 그 뷰를 격리하는 조건이고, 화면은 감정 키가 없는 간선을 실선으로 그린다.
 */
export const characterGraphSchema = z.strictObject({
  animeTitle: z.string(),
  ...boundaryShape,
  imageMode: z.enum(['image', 'text']).optional(),
  characters: z
    .array(
      z.strictObject({
        name: z.string(),
        alias: z.string(),
        image: z.string().min(1).optional(),
        color: hexColorSchema.optional(),
        x: unitIntervalSchema.optional(),
        y: unitIntervalSchema.optional(),
        groupTag: z.array(z.string()),
        description: z.string(),
        subDescription: z.array(
          z.strictObject({ title: z.string(), content: z.string() }),
        ),
        relations: z.array(
          z.strictObject({
            characterName: z.string(),
            tag: z.array(z.string()).min(2),
            description: z.string(),
          }),
        ),
      }),
    )
    .min(1),
  relationType: z.array(
    z.strictObject({ color: hexColorSchema, name: z.string() }),
  ),
  relationLine: z.array(
    z.strictObject({
      type: z.enum(['solid', 'zigzag', 'dashed', 'dotted']),
      name: z.enum(RELATION_EMOTIONS),
    }),
  ),
})

/** 블록 03 — 시즌별 요약 카드. 본문은 미확보 시 빈 문자열이다. */
export const seasonSummarySchema = z.strictObject({
  season: z
    .array(
      z.strictObject({
        seasonNum: positiveInt,
        summaryTitle: z.string(),
        startEpNum: positiveInt,
        endEpNum: positiveInt,
        summaryDescription: z.string(),
      }),
    )
    .min(1),
})

/** 블록 04 — 단서 정리: "지금까지 공개된 것만"(게이팅은 payload 생산 시점에 끝났다). */
export const clueBoardSchema = z.strictObject({
  ...boundaryShape,
  clue: z.array(episodeStampedItemSchema),
})

/** 블록 05 — 최근 타임라인. 받은 순서(회차 오름차순) 그대로 그린다. */
export const timelineSchema = z.strictObject({
  ...boundaryShape,
  timeline: z.array(episodeStampedItemSchema).min(1),
})

/**
 * 블록 06 — 삽입곡 정리. 정본 `contracts/fe-view/06-music-releases.schema.json`의 1:1 strict
 * 번역이다(ARCH-FDH-149 §6 D-1) — 계약이 `additionalProperties: false`라 미지 키는 계약 위반이고,
 * 파싱 실패는 블록 숨김(덜 보여주기)으로 떨어진다. `music[]`는 받은 순서·개수 그대로 그린다.
 * 두 링크는 계약이 항상 채운다 — 승인 링크 또는 fallback 검색 URL(판별은 `blocks/music-links.ts`).
 */
export const musicReleasesSchema = z.strictObject({
  seasonId: z.number().int().positive(),
  episodeId: z.number().int().positive(),
  episodeAbsolute: z.number().int().positive(),
  music: z.array(
    z.strictObject({
      title: z.string(),
      type: z.string(),
      youtubeLink: z.string().url(),
      spotifyLink: z.string().url(),
    }),
  ),
})

/** 블록 07 — 세계관 메모. */
export const worldMemoSchema = z.strictObject({
  ...boundaryShape,
  worldMemo: z.array(titledItemSchema),
})

/** 블록 08 — 전투 기록. `endEp`가 null이면 아직 끝나지 않은 전투다. */
export const battleRecordSchema = z.strictObject({
  note: z.string(),
  battle: z.array(
    z.strictObject({
      startEp: positiveInt,
      endEp: z.number().int().nullable(),
      title: z.string(),
      titleSub: z.string(),
      place: z.string(),
      cause: z.string(),
      sidesLabel: z.string(),
      sides: z.array(
        z.strictObject({
          name: z.string(),
          forces: z.array(
            z.strictObject({
              role: z.string(),
              members: z.array(z.string()),
            }),
          ),
        }),
      ),
      result: z.string(),
      aftermath: z.array(z.string()),
    }),
  ),
})

const deductionColumnSchema = z.array(
  z.strictObject({ title: z.string(), detail: z.string().optional() }),
)
const columnCountSchema = z.number().int().min(0).optional()

/**
 * 블록 09 — 증거/추론 보드: 고정 4열. `inference`는 근거가 없으면 비는 선택 열이고, 부재와 빈
 * 배열을 같게 그린다. 열 제목은 payload에 없다 — 화면 문구다.
 */
export const deductionBoardSchema = z.strictObject({
  scope: z.string().optional(),
  meta: z
    .strictObject({
      fact: columnCountSchema,
      evidence: columnCountSchema,
      inference: columnCountSchema,
      suspicion: columnCountSchema,
    })
    .optional(),
  columns: z.strictObject({
    fact: deductionColumnSchema,
    evidence: deductionColumnSchema,
    inference: deductionColumnSchema.optional(),
    suspicion: deductionColumnSchema,
  }),
})

/**
 * 블록 10 — 능력 정리: (사용자·능력·설명) 3열 고정. 열 헤더는 payload에 없다 — 화면 문구다.
 * `description`은 근거가 없으면 빈 문자열이고 행은 유지된다.
 */
export const abilityTableSchema = z.strictObject({
  block: z.string().optional(),
  rangeLabel: z.string().optional(),
  caption: z.string().optional(),
  rows: z.array(
    z.strictObject({
      user: z.string(),
      ability: z.string(),
      description: z.string(),
    }),
  ),
})
