package com.yris.core.event.dto.api.external.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 이벤트 댓글 쓰기 요청 본문.
 *
 * <p>검증 전에 앞뒤 공백을 접는다 — record 의 Bean Validation 은 할당이 끝난 값을 보므로 컴팩트 생성자에서 접어야 검증이 접힌 값을 본다. {@code
 * strip}을 쓰는 것은 전각 공백 같은 유니코드 공백도 공백으로 보기 위해서다.
 *
 * <p>{@code guestName}에는 형식 제약을 달지 않는다. 회원이면 무시하는 칸이라, 여기서 길이를 검사하면 회원이 보낸 쓰지도 않을 값 때문에 400 이 난다.
 * 비회원의 필수·길이 검사는 컨트롤러가 한다.
 *
 * <p>{@code result}는 쓴 화면의 게임 결과다 — 회원·비회원 모두 실을 수 있고, 결과 없이 쓰면 빠진다. 게임 이름과 결과 코드의 뜻은 이벤트 화면이 읽으므로
 * 여기서는 글자 종류와 길이만 본다.
 *
 * @param content 본문 — 앞뒤 공백 제거 뒤 1~300자
 * @param guestName 비회원 이름 — 비회원이면 앞뒤 공백 제거 뒤 2~12자 필수, 회원이면 무시
 * @param result 게임 결과 — 없으면 결과 없이 쓴다
 */
public record EventCommentCreateRequest(
    @NotBlank @Size(max = 300) String content, String guestName, @Valid GameResultRequest result) {

  public EventCommentCreateRequest {
    content = content == null ? null : content.strip();
    guestName = guestName == null ? null : guestName.strip();
  }

  /**
   * 게임 결과.
   *
   * @param game 게임 이름 — 영문 소문자로 시작하는 소문자·숫자·하이픈 1~16자(예: {@code exam})
   * @param code 결과 코드 — 영문·숫자·점·하이픈 1~64자(예: {@code 823})
   */
  public record GameResultRequest(
      @NotNull @Pattern(regexp = "[a-z][a-z0-9-]{0,15}", message = "게임 이름 형식이 아니다") String game,
      @NotNull @Pattern(regexp = "[A-Za-z0-9.-]{1,64}", message = "결과 코드 형식이 아니다") String code) {}
}
