package com.yris.admin.reveal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.reveal.exception.NameRevealException;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 묶음 참조 — 경로에 실리는 문자만 쓰고, 정규형 하나만 받는다. */
class GroupRefTest {

  @Test
  @DisplayName("/·%·공백·한글·:이 든 키도 경로 안전 문자로 왕복한다")
  void roundTripsKeysWithPathCharacters() {
    for (String key : List.of("Mr. 2/Bon %20 클레이:x", "51:character:nami", "?#&=+")) {
      String ref = GroupRef.encode(key);

      assertThat(ref).matches("[A-Za-z0-9_-]+");
      assertThat(GroupRef.decode(ref)).isEqualTo(key);
    }
  }

  @Test
  @DisplayName("빈 값·base64url 아님·패딩·UTF-8 아님·남는 비트가 다른 참조는 invalid-query다")
  void rejectsNonCanonicalReferences() {
    String padded = GroupRef.encode("A") + "==";
    for (String ref : List.of("", " ", "!!!", padded, "_w", "QR")) {
      assertThatThrownBy(() -> GroupRef.decode(ref))
          .as(ref)
          .isInstanceOf(NameRevealException.class)
          .extracting(exception -> ((NameRevealException) exception).getErrorCode())
          .isEqualTo(ErrorCode.INVALID_QUERY);
    }
  }
}
