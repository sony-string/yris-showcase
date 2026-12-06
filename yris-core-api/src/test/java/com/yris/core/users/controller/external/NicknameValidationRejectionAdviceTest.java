package com.yris.core.users.controller.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.jayway.jsonpath.JsonPath;
import com.yris.core.common.exception.GlobalExceptionHandler;
import com.yris.core.common.security.AccessTokenAuthenticationFilter;
import com.yris.core.common.security.AuthenticatedUserArgumentResolver;
import com.yris.core.users.service.NicknameAttemptLimit;
import com.yris.core.users.service.UserProfileService;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 닉네임 칸 400을 세는 어드바이스가 있든 없든 400 본문이 같은지 — 같은 컨트롤러·같은 전역 처리기에 어드바이스만 넣고 뺀 두 MockMvc로 견준다
 * (SPEC-FDH-327-api §3.2, 케이스 25). 세는 범위는 웹 슬라이스({@code UserProfileControllerTest})가 본다.
 */
class NicknameValidationRejectionAdviceTest {

  private static final long USER_ID = 7L;
  private static final String BODY =
      "{\"nickname\":\"아리스 왕자\",\"gender\":\"MALE\",\"countryCode\":\"KR\"}";

  private final UserProfileService userProfileService = mock(UserProfileService.class);
  private final NicknameAttemptLimit attemptLimit = mock(NicknameAttemptLimit.class);
  private final GlobalExceptionHandler globalExceptionHandler = new GlobalExceptionHandler();

  @Test
  @DisplayName("어드바이스가 있든 없든 키·type·title·detail·instance가 한 글자도 같고, 있을 때만 센다")
  void bodyIsTheSameWithOrWithoutAdvice() throws Exception {
    given(attemptLimit.enabled()).willReturn(true);
    MockMvc with =
        mvc(
            new NicknameValidationRejectionAdvice(providerOf(attemptLimit), globalExceptionHandler),
            globalExceptionHandler);
    MockMvc without = mvc(globalExceptionHandler);

    MockHttpServletResponse counted = save(with);
    MockHttpServletResponse plain = save(without);

    assertThat(counted.getStatus()).isEqualTo(400).isEqualTo(plain.getStatus());
    Map<String, Object> countedBody = JsonPath.read(bodyOf(counted), "$");
    Map<String, Object> plainBody = JsonPath.read(bodyOf(plain), "$");
    assertThat(countedBody).containsOnlyKeys("type", "title", "status", "detail", "instance");
    assertThat(countedBody).isEqualTo(plainBody);
    assertThat(countedBody).containsEntry("type", "invalid-request");
    verify(attemptLimit).countRejection(USER_ID);
  }

  private MockMvc mvc(Object... advices) {
    return MockMvcBuilders.standaloneSetup(new UserProfileController(userProfileService))
        .setCustomArgumentResolvers(new AuthenticatedUserArgumentResolver())
        .setControllerAdvice(advices)
        .build();
  }

  private static MockHttpServletResponse save(MockMvc mvc) throws Exception {
    return mvc.perform(
            put("/v1/users/me/profile")
                .requestAttr(AccessTokenAuthenticationFilter.AUTHENTICATED_USER_ID, USER_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(BODY))
        .andReturn()
        .getResponse();
  }

  private static String bodyOf(MockHttpServletResponse response) throws Exception {
    return response.getContentAsString(StandardCharsets.UTF_8);
  }

  @SuppressWarnings("unchecked")
  private static ObjectProvider<NicknameAttemptLimit> providerOf(NicknameAttemptLimit limit) {
    ObjectProvider<NicknameAttemptLimit> provider = mock(ObjectProvider.class);
    given(provider.getIfAvailable()).willReturn(limit);
    return provider;
  }
}
