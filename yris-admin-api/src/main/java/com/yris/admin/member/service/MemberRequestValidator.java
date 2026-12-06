package com.yris.admin.member.service;

import com.yris.admin.member.dto.interdomain.command.ChangeMemberNicknameCommand;
import com.yris.admin.member.dto.interdomain.query.MemberSearchQuery;
import com.yris.admin.member.exception.MemberException;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 검색 본문·변경 본문 검사(SPEC-FDH-294-admin-be §3.1·§3.3) — {@code InquiryQueryValidator} 선례.
 *
 * <p><strong>애노테이션 검증에 맡기지 않는다.</strong> 검사 순서가 계약이고(처음 걸린 하나만 낸다), 형식 위반은 {@code invalid-request}가
 * 아니라 {@code nickname-invalid-format}이라 프레임워크 검증으로는 순서도 슬러그도 지킬 수 없다.
 *
 * <p>여기까지는 DB를 읽지 않는다. 위반 {@code detail}에는 어긴 칸 이름만 쓰고 값은 쓰지 않는다(LD-7).
 */
final class MemberRequestValidator {

  static final String BY_NICKNAME = "nickname";
  static final String BY_EMAIL = "email";
  static final String BY_UID = "uid";

  static final int FIRST_PAGE = 1;
  static final int DEFAULT_SIZE = 20;
  static final int MAX_SIZE = 100;

  /** 검색어 상한 — {@code user_email.email} 칸 폭과 같다. */
  static final int MAX_QUERY_LENGTH = 320;

  /** 사유 상한 — Java {@code String.length()} 기준(이모지는 2자). */
  static final int MAX_REASON_LENGTH = 200;

  /**
   * 정식 UUID 표기 — core {@code UserProfileInternalController}와 같은 식. {@code UUID.fromString}은 비정규 표기도
   * 받는다.
   */
  private static final Pattern CANONICAL_UUID =
      Pattern.compile(
          "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

  private static final Pattern NICKNAME_CODE = Pattern.compile("^[0-9]{6}$");

  /** {@code LIKE}에서 뜻을 갖는 문자를 글자 그대로 만드는 이스케이프 문자 — 쿼리의 {@code ESCAPE '\'}와 짝이다. */
  private static final String LIKE_ESCAPE = "\\";

  private MemberRequestValidator() {}

  /**
   * 검색 본문 — 검사 순서는 {@code by} → {@code q} → {@code page} → {@code size}.
   *
   * @throws MemberException 처음 어긴 칸의 {@code invalid-request}
   */
  static SearchCriteria search(MemberSearchQuery query) {
    String by = by(query.by());
    String q = query.q() == null ? "" : query.q().strip();
    if (q.length() > MAX_QUERY_LENGTH) {
      throw MemberException.invalidRequest("q");
    }
    int page = query.page() == null ? FIRST_PAGE : query.page();
    if (page < FIRST_PAGE) {
      throw MemberException.invalidRequest("page");
    }
    int size = query.size() == null ? DEFAULT_SIZE : query.size();
    if (size < 1 || size > MAX_SIZE) {
      throw MemberException.invalidRequest("size");
    }
    return SearchCriteria.of(by, q, page, size);
  }

  /**
   * 변경 본문 — 칸(위에서 아래) → 같은 이름 → 형식 → 경로 {@code uid} 순으로 보고 처음 걸린 하나만 낸다(ARCH-FDH-294 §5).
   *
   * @throws MemberException 본문 위반 400 {@code invalid-request}, 형식 위반 400 {@code
   *     nickname-invalid-format}, 정식 표기가 아닌 {@code uid} 404 {@code member-not-found}
   */
  static ValidatedChange nicknameChange(ChangeMemberNicknameCommand command) {
    if (command.nickname() == null) {
      throw MemberException.invalidRequest("nickname");
    }
    if (command.expectedNickname() == null || command.expectedNickname().isBlank()) {
      throw MemberException.invalidRequest("expectedNickname");
    }
    if (command.expectedNicknameCode() == null
        || !NICKNAME_CODE.matcher(command.expectedNicknameCode()).matches()) {
      throw MemberException.invalidRequest("expectedNicknameCode");
    }
    String reason = command.reason() == null ? "" : command.reason().strip();
    if (reason.isEmpty() || reason.length() > MAX_REASON_LENGTH) {
      throw MemberException.invalidRequest("reason");
    }
    if (command.nickname().equals(command.expectedNickname())) {
      throw MemberException.invalidRequest("nickname");
    }
    if (!NicknameRules.matchesFormat(command.nickname())) {
      throw MemberException.nicknameInvalidFormat();
    }
    UUID uid = canonicalUid(command.uid()).orElseThrow(MemberException::notFound);
    return new ValidatedChange(
        uid,
        command.nickname(),
        reason,
        command.expectedNickname(),
        Long.parseLong(command.expectedNicknameCode()),
        command.actorName());
  }

  /** 정식 표기면 그 UUID, 아니면 비어 있다 — 상세·변경 경로와 {@code uid} 검색이 같은 식을 쓴다. */
  static Optional<UUID> canonicalUid(String raw) {
    if (raw == null || !CANONICAL_UUID.matcher(raw).matches()) {
      return Optional.empty();
    }
    return Optional.of(UUID.fromString(raw));
  }

  private static String by(String raw) {
    String by = raw == null ? "" : raw.strip();
    if (by.isEmpty()) {
      return BY_NICKNAME;
    }
    if (!by.equals(BY_NICKNAME) && !by.equals(BY_EMAIL) && !by.equals(BY_UID)) {
      throw MemberException.invalidRequest("by");
    }
    return by;
  }

  /**
   * 검사를 마친 검색 조건. 거르기 셋 중 많아야 하나가 채워진다.
   *
   * <p>{@link #toString()}에 패턴·이메일 값을 넣지 않는다 — 둘 다 검색어에서 왔다(LD-7).
   *
   * @param nicknamePattern 닉네임 부분 일치 패턴 — 소문자, 와일드카드 이스케이프, 앞뒤 {@code %}
   * @param email 이메일 정확 일치 값 — 소문자
   * @param uid 회원 식별번호 정확 일치 값
   * @param matchesNothing 정식 표기가 아닌 {@code uid} 검색 — DB를 읽지 않고 0건이다(US-1.4)
   */
  record SearchCriteria(
      String nicknamePattern, String email, UUID uid, boolean matchesNothing, int page, int size) {

    static SearchCriteria of(String by, String q, int page, int size) {
      if (q.isEmpty()) {
        return new SearchCriteria(null, null, null, false, page, size);
      }
      return switch (by) {
        case BY_EMAIL ->
            new SearchCriteria(null, q.toLowerCase(Locale.ROOT), null, false, page, size);
        case BY_UID ->
            canonicalUid(q)
                .map(uid -> new SearchCriteria(null, null, uid, false, page, size))
                .orElseGet(() -> new SearchCriteria(null, null, null, true, page, size));
        default -> new SearchCriteria(likePattern(q), null, null, false, page, size);
      };
    }

    private static String likePattern(String q) {
      String escaped =
          q.replace(LIKE_ESCAPE, LIKE_ESCAPE + LIKE_ESCAPE)
              .replace("%", LIKE_ESCAPE + "%")
              .replace("_", LIKE_ESCAPE + "_");
      return "%" + escaped.toLowerCase(Locale.ROOT) + "%";
    }

    @Override
    public String toString() {
      return "SearchCriteria[nicknamePattern=%s, email=%s, uid=%s, matchesNothing=%s, page=%d, size=%d]"
          .formatted(
              nicknamePattern == null ? "null" : "(set)",
              email == null ? "null" : "(set)",
              uid == null ? "null" : "(set)",
              matchesNothing,
              page,
              size);
    }
  }

  /**
   * 검사를 마친 변경 요청. {@link #toString()}에 닉네임·사유 값을 넣지 않는다.
   *
   * @param reason 앞뒤 공백을 지운 사유 — 이 값을 저장한다
   * @param expectedNicknameCode 화면이 본 코드의 숫자 값
   */
  record ValidatedChange(
      UUID uid,
      String nickname,
      String reason,
      String expectedNickname,
      long expectedNicknameCode,
      String actorName) {

    @Override
    public String toString() {
      return "ValidatedChange[expectedNicknameCode=%d, actorName=%s]"
          .formatted(expectedNicknameCode, actorName);
    }
  }
}
