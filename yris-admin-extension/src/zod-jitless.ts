import { z } from 'zod'

/**
 * 확장 번들에서 Zod의 eval 확인을 끈다 (SPEC-FDH-230-ext §6).
 *
 * Zod 4는 첫 객체 스키마를 만들 때 `new Function("")`으로 eval이 되는지 묻는다. MV3 확장 CSP는 eval을
 * 막아 Zod가 예외를 삼키고 느린 길로 가지만, 크롬은 막은 시도를 CSP 위반으로 서비스 워커 콘솔과 확장
 * 카드 「오류」에 남긴다. `jitless`면 묻지 않는다.
 *
 * 스키마를 만들기 전에 돌아야 하므로 입구(`background.ts`)가 **맨 먼저** import한다. 화면과 같이 쓰는
 * 규약 파일(`src/schemas/netflix-extension.ts`)은 건드리지 않는다.
 */
z.config({ jitless: true })
