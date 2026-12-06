import { describe, expect, it } from 'vitest'
import source from './netflix-extension.ts?raw'

/**
 * 규약 사본 지문 (SPEC-FDH-230-ext 케이스 39 · SPEC-FDH-230-web 케이스 119b · SPEC-FDH-409-admin W23·X20).
 *
 * `netflix-extension.ts`는 `yris-admin-extension`(정본)과 `yris-admin-web`(사본)에 같은 내용으로 있다.
 * 두 레포의 이 테스트가 같은 지문을 고정한다 — 한쪽만 고치면 그쪽 테스트가 실패한다. 파일을 바꿀 때는
 * 두 레포를 함께 고치고 아래 값도 두 레포에서 함께 바꾼다(모양이 바뀌면 `protocol`도 올린다).
 */
const CONTRACT_SHA256 =
  'bf86d0bf64a0767ba9ad354ab4b9076d3e1a49465176fd04a5d697a73c5eb399'

async function sha256(text: string): Promise<string> {
  const digest = await crypto.subtle.digest(
    'SHA-256',
    new TextEncoder().encode(text),
  )
  return Array.from(new Uint8Array(digest), (byte) =>
    byte.toString(16).padStart(2, '0'),
  ).join('')
}

describe('규약 사본', () => {
  it('케이스 39·W23·X20 — 규약 6 netflix-extension.ts의 SHA-256(LF)이 두 레포가 고정한 값과 같다', async () => {
    expect(await sha256(source.replaceAll('\r\n', '\n'))).toBe(CONTRACT_SHA256)
  })
})
