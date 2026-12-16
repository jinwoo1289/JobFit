package com.jinwoo.jobfit.domain.instant.controller;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class ClientIpResolverTest {

    @Test
    void resolve_usesRightmostForwardedFor_soClientPrependedValuesAreIgnored() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.1");
        // 클라이언트가 위조해 넣은 값(9.9.9.9)은 왼쪽에, 프록시가 붙인 실제 접속 IP는 오른쪽 끝에 온다.
        request.addHeader("X-Forwarded-For", "9.9.9.9, 203.0.113.7");

        assertThat(ClientIpResolver.resolve(request)).isEqualTo("203.0.113.7");
    }

    @Test
    void resolve_trimsAndSkipsBlankEntries() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", " 203.0.113.7 , ");

        assertThat(ClientIpResolver.resolve(request)).isEqualTo("203.0.113.7");
    }

    @Test
    void resolve_withoutForwardedFor_usesRemoteAddr() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.1");

        assertThat(ClientIpResolver.resolve(request)).isEqualTo("10.0.0.1");
    }
}
