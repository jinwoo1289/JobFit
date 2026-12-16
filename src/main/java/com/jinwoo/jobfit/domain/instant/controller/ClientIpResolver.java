package com.jinwoo.jobfit.domain.instant.controller;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;

/**
 * 호출 상한에 쓸 클라이언트 IP를 정한다.
 *
 * <p>Render는 프록시 뒤에서 동작해 remoteAddr이 프록시 주소가 되므로 X-Forwarded-For를 본다.
 * 클라이언트가 직접 넣은 X-Forwarded-For 값은 헤더 왼쪽에 남고, 프록시는 실제 접속 IP를 오른쪽 끝에 덧붙인다.
 * 그래서 왼쪽 값을 쓰면 헤더 위조로 상한을 우회할 수 있어, 오른쪽 끝 값을 쓴다.
 * 단, 앞단 프록시가 여러 겹이면 오른쪽 끝이 실제 클라이언트가 아니라 중간 프록시일 수 있다(배포 환경에서 실제 헤더 확인 필요).
 *
 * <p>프록시 구조 확인용으로 헤더 전체·항목 수·선택된 IP·remoteAddr를 DEBUG로만 남긴다. IP는 개인정보라 INFO 이상으로는 남기지 않는다.
 * 확인할 때만 LOGGING_LEVEL_COM_JINWOO_JOBFIT_DOMAIN_INSTANT=DEBUG로 잠시 켠다.
 */
@Slf4j
public final class ClientIpResolver {

    private static final String FORWARDED_FOR = "X-Forwarded-For";

    private ClientIpResolver() {
    }

    public static String resolve(HttpServletRequest request) {
        String forwardedFor = request.getHeader(FORWARDED_FOR);
        String[] entries = forwardedFor == null ? new String[0] : forwardedFor.split(",");
        String resolved = rightmostNonBlank(entries);
        if (resolved == null) {
            resolved = request.getRemoteAddr();
        }
        log.debug("클라이언트 IP 판별: X-Forwarded-For=[{}], 항목 수={}, 선택={}, remoteAddr={}",
                forwardedFor, entries.length, resolved, request.getRemoteAddr());
        return resolved;
    }

    private static String rightmostNonBlank(String[] entries) {
        for (int i = entries.length - 1; i >= 0; i--) {
            String entry = entries[i].trim();
            if (!entry.isEmpty()) {
                return entry;
            }
        }
        return null;
    }
}
