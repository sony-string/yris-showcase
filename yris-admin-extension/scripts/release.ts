import { createHash } from 'node:crypto'
import { crc32, deflateRawSync } from 'node:zlib'

/**
 * 릴리스 패키지의 검사·zip·노트 (SPEC-FDH-230-ext §6 「운영 배포」, 케이스 41, LD-9).
 *
 * `package.ts`가 운영 빌드(`dist`)를 이 함수들로 검사하고 zip으로 묶는다. 파일 시스템을 만지지 않는
 * 순수 함수만 둔다 — 테스트가 그대로 부른다.
 */

/** 운영 확장 ID — 매니페스트 `key`가 정한다. 바뀌면 어드민 화면이 확장을 못 찾는다. */
export const EXPECTED_EXTENSION_ID = 'nhakhfcmenccbpdephoefnneomcalcam'

export const RELEASE_NAME = 'yris-admin-extension'

const TAG = /^v(\d+\.\d+\.\d+)$/

/** `v0.2.0` → `0.2.0`. 꼴이 다르면 null. */
export function versionOfTag(tag: string): string | null {
  return TAG.exec(tag)?.[1] ?? null
}

export function zipFileName(version: string): string {
  return `${RELEASE_NAME}-v${version}.zip`
}

/** 크롬의 확장 ID 계산 — 공개키 DER의 SHA-256 앞 32자리 16진수를 `0-9a-f` → `a-p`로 바꾼다. */
export function extensionIdOf(key: string): string {
  const digest = createHash('sha256')
    .update(Buffer.from(key, 'base64'))
    .digest('hex')
  return digest
    .slice(0, 32)
    .replace(/[0-9a-f]/g, (digit) =>
      String.fromCharCode(97 + Number.parseInt(digit, 16)),
    )
}

export interface ReleaseInput {
  /** `dist/manifest.json`. */
  readonly manifest: Record<string, unknown>
  /** `package.json`의 `version`. */
  readonly packageVersion: string
  /** 태그에서 돌 때 그 태그(`vX.Y.Z`). 로컬 실행은 null. */
  readonly tag: string | null
}

/** 운영 릴리스로 내보내면 안 되는 이유들. 비어 있으면 통과. */
export function releaseProblems(input: ReleaseInput): string[] {
  const { manifest, packageVersion, tag } = input
  const problems: string[] = []
  const version = manifest.version

  if (version !== packageVersion) {
    problems.push(
      `매니페스트 version(${String(version)})이 package.json version(${packageVersion})과 다르다`,
    )
  }
  if (tag !== null) {
    const tagVersion = versionOfTag(tag)
    if (tagVersion === null) {
      problems.push(`태그 ${tag}가 vX.Y.Z 꼴이 아니다`)
    } else if (tagVersion !== version) {
      problems.push(
        `태그 ${tag}와 매니페스트 version(${String(version)})이 다르다`,
      )
    }
  }
  if (
    JSON.stringify(manifest.externally_connectable ?? {}).includes('localhost')
  ) {
    problems.push(
      '운영 매니페스트 externally_connectable에 localhost가 있다(개발 빌드다)',
    )
  }
  if (typeof manifest.key !== 'string') {
    problems.push('매니페스트에 key가 없다')
  } else if (extensionIdOf(manifest.key) !== EXPECTED_EXTENSION_ID) {
    problems.push(
      `key로 계산한 확장 ID(${extensionIdOf(manifest.key)})가 ${EXPECTED_EXTENSION_ID}가 아니다`,
    )
  }
  return problems
}

export interface ZipEntry {
  /** zip 안 경로(`/` 구분, 앞에 `/` 없음). */
  readonly name: string
  readonly data: Uint8Array
}

/** 1980-01-01 00:00 — 같은 입력이면 같은 zip이 나오게 시각을 고정한다. */
const DOS_TIME = 0
const DOS_DATE = (0 << 9) | (1 << 5) | 1
/** 만든 곳 Unix(3), zip 2.0. 풀면 파일 권한이 644가 된다. */
const MADE_BY = (3 << 8) | 20
const FILE_MODE = (0o100644 << 16) >>> 0
const UTF8_NAMES = 0x0800

/**
 * 파일들을 zip 하나로 묶는다(deflate). 항목 순서는 받은 순서이고 디렉터리 항목은 두지 않는다 — 풀면
 * 경로대로 폴더가 생긴다. 외부 의존성 없이 `node:zlib`만 쓴다.
 */
export function createZip(entries: readonly ZipEntry[]): Buffer {
  const locals: Buffer[] = []
  const centrals: Buffer[] = []
  let offset = 0

  for (const entry of entries) {
    const name = Buffer.from(entry.name, 'utf8')
    const compressed = deflateRawSync(entry.data, { level: 9 })
    const crc = crc32(entry.data)

    const local = Buffer.alloc(30)
    local.writeUInt32LE(0x04034b50, 0)
    local.writeUInt16LE(20, 4)
    local.writeUInt16LE(UTF8_NAMES, 6)
    local.writeUInt16LE(8, 8)
    local.writeUInt16LE(DOS_TIME, 10)
    local.writeUInt16LE(DOS_DATE, 12)
    local.writeUInt32LE(crc, 14)
    local.writeUInt32LE(compressed.length, 18)
    local.writeUInt32LE(entry.data.length, 22)
    local.writeUInt16LE(name.length, 26)
    local.writeUInt16LE(0, 28)
    locals.push(local, name, compressed)

    const central = Buffer.alloc(46)
    central.writeUInt32LE(0x02014b50, 0)
    central.writeUInt16LE(MADE_BY, 4)
    central.writeUInt16LE(20, 6)
    central.writeUInt16LE(UTF8_NAMES, 8)
    central.writeUInt16LE(8, 10)
    central.writeUInt16LE(DOS_TIME, 12)
    central.writeUInt16LE(DOS_DATE, 14)
    central.writeUInt32LE(crc, 16)
    central.writeUInt32LE(compressed.length, 20)
    central.writeUInt32LE(entry.data.length, 24)
    central.writeUInt16LE(name.length, 28)
    central.writeUInt16LE(0, 30)
    central.writeUInt16LE(0, 32)
    central.writeUInt16LE(0, 34)
    central.writeUInt16LE(0, 36)
    central.writeUInt32LE(FILE_MODE, 38)
    central.writeUInt32LE(offset, 42)
    centrals.push(central, name)

    offset += local.length + name.length + compressed.length
  }

  const directory = Buffer.concat(centrals)
  const end = Buffer.alloc(22)
  end.writeUInt32LE(0x06054b50, 0)
  end.writeUInt16LE(0, 4)
  end.writeUInt16LE(0, 6)
  end.writeUInt16LE(entries.length, 8)
  end.writeUInt16LE(entries.length, 10)
  end.writeUInt32LE(directory.length, 12)
  end.writeUInt32LE(offset, 16)
  end.writeUInt16LE(0, 20)
  return Buffer.concat([...locals, directory, end])
}

/** `sha256sum` 꼴 한 줄 — `shasum -a 256 -c`로 바로 확인할 수 있다. */
export function sha256Line(data: Uint8Array, fileName: string): string {
  return `${createHash('sha256').update(data).digest('hex')}  ${fileName}\n`
}

/** Release 본문 첫머리. 그 뒤에 GitHub 자동 노트가 붙는다. */
export function releaseNotes(version: string): string {
  const zip = zipFileName(version)
  return [
    `**운영 어드민(admin.example.com) 전용** OTT(넷플릭스·TVING·쿠팡플레이) 수집 확장 v${version}.`,
    '',
    '설치',
    `1. 아래 Assets에서 \`${zip}\`을 받아 압축을 푼다.`,
    '2. 크롬 `chrome://extensions` → 오른쪽 위 「개발자 모드」를 켠다.',
    '3. 「압축해제된 확장 프로그램을 로드」 → 푼 폴더를 고른다.',
    `4. 카드의 ID가 \`${EXPECTED_EXTENSION_ID}\`인지 본다.`,
    '',
    '업데이트는 새 zip을 같은 폴더에 덮어 풀고 확장 카드의 새로고침을 누른다.',
    '',
  ].join('\n')
}
