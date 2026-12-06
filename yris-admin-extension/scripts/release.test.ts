import { inflateRawSync, crc32 } from 'node:zlib'
import { describe, expect, it } from 'vitest'
import { EXTENSION_KEY } from '../src/manifest'
import {
  createZip,
  EXPECTED_EXTENSION_ID,
  extensionIdOf,
  releaseNotes,
  releaseProblems,
  sha256Line,
  versionOfTag,
  zipFileName,
} from './release'

/** 릴리스 패키지 검사·zip (SPEC-FDH-230-ext §6 「운영 배포」, 케이스 41). */

const RELEASE_MANIFEST = {
  version: '0.2.0',
  key: EXTENSION_KEY,
  externally_connectable: { matches: ['https://admin.example.com/*'] },
}

/** zip 중앙 디렉터리를 읽어 항목 이름·내용을 되살린다(검증용 최소 판독기). */
function readZip(zip: Buffer): { name: string; data: Buffer }[] {
  const end = zip.length - 22
  expect(zip.readUInt32LE(end)).toBe(0x06054b50)
  const count = zip.readUInt16LE(end + 10)
  let cursor = zip.readUInt32LE(end + 16)
  const entries: { name: string; data: Buffer }[] = []
  for (let index = 0; index < count; index++) {
    expect(zip.readUInt32LE(cursor)).toBe(0x02014b50)
    const crc = zip.readUInt32LE(cursor + 16)
    const size = zip.readUInt32LE(cursor + 20)
    const nameLength = zip.readUInt16LE(cursor + 28)
    const local = zip.readUInt32LE(cursor + 42)
    const name = zip.toString('utf8', cursor + 46, cursor + 46 + nameLength)
    const localNameLength = zip.readUInt16LE(local + 26)
    const start = local + 30 + localNameLength
    const data = inflateRawSync(zip.subarray(start, start + size))
    expect(crc32(data)).toBe(crc)
    entries.push({ name, data })
    cursor += 46 + nameLength
  }
  return entries
}

describe('릴리스 검사', () => {
  it('케이스 41 — 운영 매니페스트·같은 버전·맞는 태그면 통과한다', () => {
    expect(
      releaseProblems({
        manifest: RELEASE_MANIFEST,
        packageVersion: '0.2.0',
        tag: 'v0.2.0',
      }),
    ).toStrictEqual([])
    expect(
      releaseProblems({
        manifest: RELEASE_MANIFEST,
        packageVersion: '0.2.0',
        tag: null,
      }),
    ).toStrictEqual([])
  })

  it('케이스 41 — 태그와 매니페스트 version이 다르면 실패한다', () => {
    expect(
      releaseProblems({
        manifest: RELEASE_MANIFEST,
        packageVersion: '0.2.0',
        tag: 'v0.2.1',
      }),
    ).toStrictEqual(['태그 v0.2.1와 매니페스트 version(0.2.0)이 다르다'])
  })

  it('케이스 41 — package.json version과 매니페스트 version이 다르거나 태그 꼴이 틀리면 실패한다', () => {
    expect(
      releaseProblems({
        manifest: RELEASE_MANIFEST,
        packageVersion: '0.3.0',
        tag: 'release-1',
      }),
    ).toStrictEqual([
      '매니페스트 version(0.2.0)이 package.json version(0.3.0)과 다르다',
      '태그 release-1가 vX.Y.Z 꼴이 아니다',
    ])
  })

  it('케이스 41 — 개발 빌드(localhost)·key 없음·다른 key는 실패한다', () => {
    const dev = {
      ...RELEASE_MANIFEST,
      externally_connectable: {
        matches: ['https://admin.example.com/*', 'http://localhost/*'],
      },
    }
    expect(
      releaseProblems({ manifest: dev, packageVersion: '0.2.0', tag: null }),
    ).toStrictEqual([
      '운영 매니페스트 externally_connectable에 localhost가 있다(개발 빌드다)',
    ])
    expect(
      releaseProblems({
        manifest: { ...RELEASE_MANIFEST, key: undefined },
        packageVersion: '0.2.0',
        tag: null,
      }),
    ).toStrictEqual(['매니페스트에 key가 없다'])
    const otherKey = Buffer.from('another public key').toString('base64')
    expect(
      releaseProblems({
        manifest: { ...RELEASE_MANIFEST, key: otherKey },
        packageVersion: '0.2.0',
        tag: null,
      })[0],
    ).toMatch(/^key로 계산한 확장 ID\(/)
  })

  it('key로 계산한 ID는 운영 확장 ID다', () => {
    expect(extensionIdOf(EXTENSION_KEY)).toBe(EXPECTED_EXTENSION_ID)
  })

  it('태그·파일 이름 꼴', () => {
    expect(versionOfTag('v1.20.3')).toBe('1.20.3')
    expect(versionOfTag('1.20.3')).toBeNull()
    expect(versionOfTag('v1.2')).toBeNull()
    expect(zipFileName('0.2.0')).toBe('yris-admin-extension-v0.2.0.zip')
  })
})

describe('zip', () => {
  it('케이스 41 — 받은 순서대로 항목을 담고, 풀면 내용과 CRC가 같다(디렉터리 항목 없음)', () => {
    const entries = [
      { name: 'manifest.json', data: Buffer.from('{"version":"0.2.0"}') },
      { name: 'icons/icon-16.png', data: Buffer.from([0x89, 0x50, 0x4e]) },
      { name: 'background.js', data: Buffer.from('a'.repeat(5000)) },
    ]

    const unzipped = readZip(createZip(entries))

    expect(unzipped.map((entry) => entry.name)).toStrictEqual([
      'manifest.json',
      'icons/icon-16.png',
      'background.js',
    ])
    expect(unzipped.map((entry) => entry.data)).toStrictEqual(
      entries.map((entry) => entry.data),
    )
  })

  it('같은 입력이면 같은 zip이다(시각 고정)', () => {
    const entries = [{ name: 'a.txt', data: Buffer.from('같은 내용') }]
    expect(createZip(entries).equals(createZip(entries))).toBe(true)
  })

  it('sha256 줄은 sha256sum 꼴이다', () => {
    expect(sha256Line(Buffer.from('abc'), 'x.zip')).toBe(
      'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad  x.zip\n',
    )
  })

  it('Release 노트는 운영 어드민 전용·zip 이름·확장 ID를 담는다', () => {
    const notes = releaseNotes('0.2.0')
    expect(notes).toContain('운영 어드민(admin.example.com) 전용')
    expect(notes).toContain('yris-admin-extension-v0.2.0.zip')
    expect(notes).toContain('nhakhfcmenccbpdephoefnneomcalcam')
  })
})
