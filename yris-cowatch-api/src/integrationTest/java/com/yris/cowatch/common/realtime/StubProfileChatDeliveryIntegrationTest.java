package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.chat.service.ChatFrameBatcher;
import com.yris.cowatch.common.event.ChatDelivery;
import com.yris.cowatch.common.event.PassThroughChatDelivery;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/** stub 프로파일의 채팅 전달 빈 — 관측 자리 없이 뜬 컨텍스트에서 본다. */
@SpringBootTest
@ActiveProfiles("stub")
@Import(TestcontainersConfiguration.class)
class StubProfileChatDeliveryIntegrationTest {

  @Autowired ApplicationContext context;

  @Test
  @DisplayName("채팅 구현(묶음)이 채팅 전달을 맡고 기본 채팅 전달 빈은 뜨지 않는다(stub)")
  void usesChatBatcherForDelivery() {
    assertThat(context.getBeanNamesForType(PassThroughChatDelivery.class)).isEmpty();
    assertThat(context.getBean(ChatDelivery.class)).isInstanceOf(ChatFrameBatcher.class);
  }
}
