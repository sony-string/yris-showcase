package com.yris.admin.blocklayout.dto.interdomain.command;

import java.util.List;

/**
 * 한 층의 반영 지시 — <strong>받은 그대로</strong>다.
 *
 * <p>블록 종류를 열거로 파싱해 담지 않는다. 어휘 밖 값은 어드민이 보낸 잘못된 요청이라 {@code 400}으로 돌려줄 대상인데, 여기서 파싱하면 그 판정이 컨트롤러의
 * 변환 자리로 올라가 서비스가 지는 검증이 아니게 된다. 순서도 같은 이유로 {@code Integer}다 — 값이 빠진 것과 0을 보낸 것을 구분해야 한다.
 *
 * @param items 세울 블록 전량. 빈 목록은 「아무 블록도 세우지 않는다」이고 {@code null}은 잘못된 요청이다
 */
public record PublishBlockLayoutCommand(List<Item> items) {

  /**
   * 세울 블록 하나.
   *
   * @param blockType 블록 종류 문자열 — 표준 10종인지는 서비스가 본다
   * @param displayOrder 자리 번호 — 1부터 빠짐없이 이어지는지는 서비스가 본다
   */
  public record Item(String blockType, Integer displayOrder) {}
}
