import { describe, expect, it } from 'vitest'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

const PREFIX = 'cowatch.sync.'

/** 문구가 쓰는 보간 이름(같은 이름을 두 번 써도 하나로 센다). */
function placeholders(text: string): string[] {
  const names = [...text.matchAll(/\{\{(\w+)\}\}/g)].map((m) => m[1] ?? '')
  return [...new Set(names)].sort()
}

describe('locales/ko.json·en.json', () => {
  const koBundle: Record<string, string> = ko
  const enBundle: Record<string, string> = en
  const koKeys = Object.keys(koBundle).filter((k) => k.startsWith(PREFIX))
  const enKeys = Object.keys(enBundle).filter((k) => k.startsWith(PREFIX))

  it('ko·en 키 집합이 같고, 키마다 보간 이름이 같고, 복수형 키가 없다 — #93', () => {
    expect(koKeys.length).toBeGreaterThan(0)
    expect([...enKeys].sort()).toStrictEqual([...koKeys].sort())
    for (const key of koKeys) {
      expect({ key, names: placeholders(enBundle[key] ?? '') }).toStrictEqual({
        key,
        names: placeholders(koBundle[key] ?? ''),
      })
    }
    const pluralKeys = [...koKeys, ...enKeys].filter((k) =>
      /_(one|other)$/.test(k),
    )
    expect(pluralKeys).toStrictEqual([])
  })
})
