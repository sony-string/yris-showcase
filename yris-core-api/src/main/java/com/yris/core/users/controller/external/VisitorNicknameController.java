package com.yris.core.users.controller.external;

import com.yris.core.common.Language;
import com.yris.core.common.web.language.RequestLanguage;
import com.yris.core.users.dto.api.external.response.RandomNicknameResponse;
import com.yris.core.users.nickname.NicknameGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 비회원 기본 이름 — 가입 때 쓰는 이름 발급기에서 하나를 뽑아 준다. 인증이 없다.
 *
 * <p>티어표 댓글의 비회원 이름 칸만 이 값으로 미리 채운다 — 다른 기능의 비회원 이름은 이 경로에 기대지 않는다(ARCH-FDH-392 LD-11). 발급기를 다른 서버로
 * 복사하지 않고 이 경로를 여는 것은 낱말 풀과 금칙어 목록을 이 서버 한 곳에만 두기 위해서다.
 *
 * <p>서비스를 거치지 않는다 — 발급기는 DB도 트랜잭션도 없이 메모리의 낱말 풀에서 끝나므로, 서비스와 조회·결과 record를 두면 값을 옮겨 담기만 한다.
 */
@RestController
@RequiredArgsConstructor
public class VisitorNicknameController {

  private final NicknameGenerator nicknameGenerator;

  /**
   * 이름의 언어는 공통 요청 언어 판정으로 정한다({@link RequestLanguage}) — {@code Accept-Language} → 화면 표시 언어 헤더 →
   * {@code ?lang=} → 영어. 어느 단계도 400을 내지 않는다.
   */
  @GetMapping("/v1/visitors/nicknames/random")
  RandomNicknameResponse random(@RequestLanguage Language language) {
    return new RandomNicknameResponse(nicknameGenerator.issue(language));
  }
}
