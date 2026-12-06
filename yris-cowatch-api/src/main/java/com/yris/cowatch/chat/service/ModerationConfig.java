package com.yris.cowatch.chat.service;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 욕설 판정기 빈 — 기동할 때 클래스패스 {@code moderation/} 목록 파일을 읽는다. 파일을 못 읽거나 금칙어가 0개면 기동이 실패한다.
 *
 * <p>{@code common.config}가 아니라 여기 둔다 — {@code common}은 도메인 레이어를 참조하지 못한다(ArchUnit 룰 1).
 */
@Configuration(proxyBeanMethods = false)
public class ModerationConfig {

  static final String[] PROFANITY_FILES = {
    "moderation/profanity-korcen.txt",
    "moderation/profanity-ldnoobw.txt",
    "moderation/profanity-yris.txt"
  };
  static final String[] HEAD_ONLY_FILES = {"moderation/profanity-head.txt"};
  static final String[] EXCEPTION_FILES = {
    "moderation/exceptions-korcen.txt", "moderation/exceptions-yris.txt"
  };

  @Bean
  ProfanityJudge profanityJudge() {
    return new ProfanityJudge(
        ProfanityWordList.load(PROFANITY_FILES),
        ProfanityWordList.load(HEAD_ONLY_FILES),
        ProfanityWordList.load(EXCEPTION_FILES));
  }
}
