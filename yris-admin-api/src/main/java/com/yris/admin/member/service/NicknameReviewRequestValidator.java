package com.yris.admin.member.service;

import com.yris.admin.crossdb.core.entity.NicknameReviewStatus;
import com.yris.admin.member.dto.interdomain.command.ConfirmNicknameReviewCommand;
import com.yris.admin.member.dto.interdomain.query.NicknameReviewPageQuery;
import com.yris.admin.member.exception.MemberException;
import java.util.List;
import java.util.UUID;

/**
 * 닉네임 검토 목록 파라미터·확인 본문 검사 — {@link MemberRequestValidator}와 같은 방식이다.
 *
 * <p><strong>애노테이션 검증에 맡기지 않는다.</strong> 검사 순서가 계약이고(처음 걸린 하나만 낸다) 슬러그가 칸마다 정해져 있다. 여기까지는 DB 를 읽지
 * 않는다. 위반 {@code detail}에는 어긴 칸 이름만 쓰고 값은 쓰지 않는다(LD-7).
 *
 * <p>페이지 기본값·상한은 회원 목록과 같은 상수를 쓴다 — 두 목록이 같은 화면 묶음이라 한쪽만 바뀌면 페이지 크기 선택지가 갈린다.
 */
final class NicknameReviewRequestValidator {

  static final String STATUS_UNREVIEWED = "UNREVIEWED";
  static final String STATUS_REVIEWED = "REVIEWED";
  static final String STATUS_ALL = "ALL";

  private NicknameReviewRequestValidator() {}

  /**
   * 목록 파라미터 — 검사 순서는 {@code status} → {@code page} → {@code size}.
   *
   * <p>{@code status}는 대문자 그대로만 받는다(앞뒤 공백은 지운다). 어휘 밖 값을 빈 결과로 흘리면 오타가 «검토할 닉네임 없음»으로 보인다.
   *
   * @throws MemberException 처음 어긴 파라미터의 {@code invalid-query}
   */
  static ListCriteria list(NicknameReviewPageQuery query) {
    List<NicknameReviewStatus> statuses = statuses(query.status());
    int page = integerOrDefault(query.page(), MemberRequestValidator.FIRST_PAGE, "page");
    if (page < MemberRequestValidator.FIRST_PAGE) {
      throw MemberException.invalidQuery("page");
    }
    int size = integerOrDefault(query.size(), MemberRequestValidator.DEFAULT_SIZE, "size");
    if (size < 1 || size > MemberRequestValidator.MAX_SIZE) {
      throw MemberException.invalidQuery("size");
    }
    return new ListCriteria(statuses, page, size);
  }

  /**
   * 확인 요청 — 본문 → 경로 {@code uid} 표기 순으로 보고 처음 걸린 하나만 낸다(닉네임 변경과 같은 순서).
   *
   * <p>점수 닉네임은 다듬지 않고 비교한다 — 판정 행의 {@code nickname}도 회원이 넣은 그대로다.
   *
   * <p>{@code uid}는 <strong>소문자</strong> 정식 표기만 받는다(SPEC-FDH-327-admin-api 케이스 42 — 대문자 {@code
   * uid}는 404). 화면은 목록이 준 소문자 값을 그대로 보낸다. 회원 상세·변경 경로({@link MemberRequestValidator#canonicalUid})는
   * 대문자도 받으므로 그 식을 거친 뒤 소문자 표기와 글자 그대로 같은지 한 번 더 본다.
   *
   * @throws MemberException 본문 위반 400 {@code invalid-request}, 소문자 정식 표기가 아닌 {@code uid} 404 {@code
   *     nickname-review-not-found}
   */
  static ValidatedConfirm confirm(ConfirmNicknameReviewCommand command) {
    if (command.judgedNickname() == null || command.judgedNickname().isBlank()) {
      throw MemberException.invalidRequest("judgedNickname");
    }
    UUID uid =
        MemberRequestValidator.canonicalUid(command.uid())
            .filter(parsed -> parsed.toString().equals(command.uid()))
            .orElseThrow(MemberException::nicknameReviewNotFound);
    return new ValidatedConfirm(uid, command.judgedNickname(), command.actorName());
  }

  private static List<NicknameReviewStatus> statuses(String raw) {
    String status = raw == null ? "" : raw.strip();
    return switch (status) {
      case "", STATUS_UNREVIEWED -> List.of(NicknameReviewStatus.UNREVIEWED);
      case STATUS_REVIEWED -> List.of(NicknameReviewStatus.REVIEWED);
      case STATUS_ALL -> List.of(NicknameReviewStatus.values());
      default -> throw MemberException.invalidQuery("status");
    };
  }

  private static int integerOrDefault(String raw, int defaultValue, String parameter) {
    if (raw == null || raw.isBlank()) {
      return defaultValue;
    }
    try {
      return Integer.parseInt(raw.strip());
    } catch (NumberFormatException exception) {
      throw MemberException.invalidQuery(parameter);
    }
  }

  /**
   * 검사를 마친 목록 조건.
   *
   * @param statuses 거를 상태 — 「전체」면 둘 다
   */
  record ListCriteria(List<NicknameReviewStatus> statuses, int page, int size) {

    ListCriteria {
      statuses = List.copyOf(statuses);
    }
  }

  /** 검사를 마친 확인 요청. {@link #toString()}에 닉네임 값을 넣지 않는다. */
  record ValidatedConfirm(UUID uid, String judgedNickname, String actorName) {

    @Override
    public String toString() {
      return "ValidatedConfirm[actorName=%s]".formatted(actorName);
    }
  }
}
