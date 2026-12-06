import { describe, expect, it } from 'vitest'
import { BLOCK_PAYLOADS } from '@/mocks/review-fixtures'
import { BLOCK_TYPES } from '../block-types'
import {
  buildPreviewModel,
  previewCardsOf,
  registeredBlockTypes,
} from './block-renderers'

describe('buildPreviewModel', () => {
  it('계약 블록 10종에 렌더 함수가 등록돼 있다', () => {
    expect(registeredBlockTypes().sort()).toStrictEqual([...BLOCK_TYPES].sort())
  })

  it.each(BLOCK_TYPES)('%s 픽스처를 카드로 세운다', (blockType) => {
    const model = buildPreviewModel(blockType, BLOCK_PAYLOADS[blockType])

    expect(model.isFallback).toBe(false)
    expect(previewCardsOf(model).length).toBeGreaterThan(0)
  })

  it('회차별 요약은 카드마다 본문 안 자리를 함께 낸다', () => {
    const model = buildPreviewModel(
      'episode-summary',
      BLOCK_PAYLOADS['episode-summary'],
    )

    expect(model.cards.map((card) => card.viewPath)).toStrictEqual([
      'summaryBase.0',
      'summaryBase.1',
      'summaryBase.2',
    ])
  })

  it('큰 리드 문단은 회차별 요약만 세운다', () => {
    const leads = BLOCK_TYPES.map((blockType) => [
      blockType,
      buildPreviewModel(blockType, BLOCK_PAYLOADS[blockType]).lead !==
        undefined,
    ])

    expect(leads.filter(([, hasLead]) => hasLead)).toStrictEqual([
      ['episode-summary', true],
    ])
  })

  it('계약 값에서 온 안내 문장은 캡션으로 서고 고칠 자리를 함께 낸다', () => {
    const model = buildPreviewModel(
      'battle-record',
      BLOCK_PAYLOADS['battle-record'],
    )

    expect(model.caption).toStrictEqual({
      text: '12화까지 시작된 전투를 기록 형식으로 정리합니다. 결과·영향은 전투가 끝난 뒤 공개됩니다.',
      // 본문 최상위 자리 — 값 교정 폼은 이 문장을 낸 키를 맨 앞에 세운다.
      viewPath: '',
      field: 'note',
    })
  })

  it('전투 기록의 안내 문장이 비면 화면 문구가 대신 선다', () => {
    const model = buildPreviewModel('battle-record', {
      view: { note: '', battle: [] },
    })

    expect(model.caption?.text).toBe(
      '본 회차까지 시작된 전투를 기록 형식으로 정리합니다. 결과·영향은 전투가 끝난 뒤 공개됩니다.',
    )
  })

  it('전투 기록은 교전 세력을 진영별로 갈라 세운다', () => {
    const model = buildPreviewModel(
      'battle-record',
      BLOCK_PAYLOADS['battle-record'],
    )
    const sides = model.cards[0].fields?.find(
      (field) => field.label === '교전 세력',
    )?.sides

    expect(sides?.map((side) => side.name)).toStrictEqual(['관측대', '밀항단'])
    expect(sides?.[0].forces).toStrictEqual([
      { role: '지휘', members: '리안' },
      { role: '참여', members: '세라 · 관측대 항해조' },
    ])
  })

  it('끝나지 않은 전투는 결과 자리에 공개 예정을 세우고 영향을 빼놓는다', () => {
    const model = buildPreviewModel(
      'battle-record',
      BLOCK_PAYLOADS['battle-record'],
    )
    const ongoing = model.cards[1]

    expect(ongoing.state).toStrictEqual({ label: '진행 중', isOpen: true })
    expect(
      ongoing.fields?.find((field) => field.label === '결과'),
    ).toStrictEqual({
      label: '결과',
      value: '아직 진행 중입니다 — 전투가 끝난 회차에 공개됩니다.',
      isPending: true,
    })
    expect(ongoing.fields?.some((field) => field.label === '영향')).toBe(false)
  })

  it('삽입곡은 주소를 본문 값이 아니라 링크로만 싣는다', () => {
    const model = buildPreviewModel(
      'music-releases',
      BLOCK_PAYLOADS['music-releases'],
    )

    expect(model.cards.every((card) => card.fields === undefined)).toBe(true)
    expect(model.cards[1].links).toStrictEqual([
      { label: 'YouTube', href: 'https://youtube.com/watch?v=mock-ed' },
      { label: 'Spotify', href: '' },
    ])
  })

  it('인물 관계도는 관계를 방향별 간선으로 세운다', () => {
    const model = buildPreviewModel(
      'character-graph',
      BLOCK_PAYLOADS['character-graph'],
    )

    expect(model.graph?.nodes.map((node) => node.name)).toStrictEqual([
      '리안',
      '세라',
      '카일',
    ])
    expect(
      model.graph?.edges.map((edge) => `${edge.from}→${edge.to}:${edge.line}`),
    ).toStrictEqual([
      '리안→세라:solid',
      '세라→리안:solid',
      '세라→카일:zigzag',
      '카일→리안:zigzag',
    ])
  })

  it('계약이 세우지 않은 인물로 가는 관계선은 그리지 않는다', () => {
    const model = buildPreviewModel('character-graph', {
      view: {
        seasonId: 1,
        episodeAbsolute: 12,
        relationType: [],
        relationLine: [],
        characters: [
          {
            name: '리안',
            alias: '관측대장',
            groupTag: [],
            description: '',
            subDescription: [],
            relations: [
              { characterName: '없는사람', tag: ['추적'], description: '' },
            ],
          },
        ],
      },
    })

    expect(model.graph?.edges).toStrictEqual([])
  })

  it('아는 10종 밖 블록은 폴백으로 선다', () => {
    const model = buildPreviewModel('spinoff-notes', {
      view: { note: '계약이 늘린 블록이다.' },
    })

    expect(model.isFallback).toBe(true)
    expect(model.slug).toBe('spinoff-notes')
  })

  it('본문이 계약과 어긋나면 블록 전체가 폴백으로 내려앉는다', () => {
    const model = buildPreviewModel('episode-summary', { view: { epNum: 1 } })

    expect(model.isFallback).toBe(true)
  })

  it('카드 하나의 렌더 예외는 그 카드만 원본 조각으로 격리한다', () => {
    const model = buildPreviewModel('world-memo', {
      view: {
        worldMemo: [
          { title: '성도 기록소', description: '봉인된 탑' },
          '문자열이라 객체가 아니다',
        ],
      },
    })

    expect(model.isFallback).toBe(false)
    expect(model.cards[0].title).toBe('성도 기록소')
    expect(model.cards[1].raw).toBe('문자열이라 객체가 아니다')
  })
})
