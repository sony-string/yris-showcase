package com.yris.core.inquiry.service;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * 폼 종류 — 카테고리의 {@code form_type} 값이 고르는 필드 묶음이다.
 *
 * <p>카테고리마다 폼을 두지 않고 종류를 공유하는 것이 요점이다: 새 카테고리 대부분은 기존 종류를 재사용하므로 행 추가로 끝나고, 필드가 정말 다른 카테고리만 종류를
 * 늘린다.
 *
 * <p>필드 순서가 화면 순서다. 비회원 폼은 회원 폼 뒤에 회신 이메일을 덧붙인 것이고, 그 필수 여부는 카테고리가 정한다.
 */
public enum FormType {
  ANIME_REQUEST(
      "anime-request",
      List.of(
          FormFieldSpec.text("requestedAnimeTitle", true, 200),
          FormFieldSpec.textarea("content", false, 2000),
          FormFieldSpec.honeypot())),
  GUIDE_ERROR_REPORT(
      "guide-error-report",
      List.of(
          FormFieldSpec.episode(),
          FormFieldSpec.select("reportType", true, FormFieldSpec.REPORT_TYPES),
          FormFieldSpec.select("blockType", false, FormFieldSpec.BLOCK_TYPES),
          FormFieldSpec.displayLanguage(),
          FormFieldSpec.textarea("content", true, 2000),
          FormFieldSpec.honeypot())),
  FREE_TEXT(
      "free-text",
      List.of(FormFieldSpec.textarea("content", true, 2000), FormFieldSpec.honeypot())),
  TITLED_TEXT(
      "titled-text",
      List.of(
          FormFieldSpec.text("title", true, 200),
          FormFieldSpec.textarea("content", true, 2000),
          FormFieldSpec.honeypot()));

  /** 비회원 폼이 덧붙이는 회신 이메일의 상한 — RFC 5321 과 컬럼 길이가 같다. */
  private static final int REPLY_EMAIL_MAX_LENGTH = 254;

  private final String code;
  private final List<FormFieldSpec> memberFields;

  FormType(String code, List<FormFieldSpec> memberFields) {
    this.code = code;
    this.memberFields = memberFields;
  }

  /** 저장·전송되는 문자열. 상수 이름이 아니라 이 값이 계약이다. */
  public String code() {
    return code;
  }

  public List<FormFieldSpec> memberFields() {
    return memberFields;
  }

  /** 비회원 폼 = 회원 폼 + 회신 이메일. 필수 여부는 카테고리의 설정이 정한다. */
  public List<FormFieldSpec> visitorFields(boolean replyEmailRequired) {
    return Stream.concat(
            memberFields.stream(),
            Stream.of(
                FormFieldSpec.email("replyEmail", replyEmailRequired, REPLY_EMAIL_MAX_LENGTH)))
        .toList();
  }

  /** 계약값을 열거로 되돌린다 — 어휘 밖이면 빈 값이다. 시드 밖 값이 행에 들어간 상태는 설정 오류다. */
  public static Optional<FormType> tryFrom(String code) {
    return Arrays.stream(values()).filter(formType -> formType.code.equals(code)).findFirst();
  }
}
