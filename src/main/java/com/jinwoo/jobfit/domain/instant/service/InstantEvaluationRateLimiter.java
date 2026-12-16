package com.jinwoo.jobfit.domain.instant.service;

import com.jinwoo.jobfit.domain.instant.exception.InstantEvaluationLimitExceededException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

/**
 * 즉석 평가 일일 호출 상한(IP당, 서비스 전체). 즉석 평가는 캐시 없이 매번 LLM을 부르므로 크레딧 보호용으로 둔다.
 *
 * <p>한계(문서화 대상):
 * <ul>
 *   <li>메모리에만 세므로 서버를 재시작하면 그날 횟수가 초기화된다. 인스턴스가 여러 대면 인스턴스마다 따로 센다.</li>
 *   <li>IP는 X-Forwarded-For 오른쪽 끝 값({@code ClientIpResolver})이라, 프록시 구성이 바뀌면 다시 확인해야 한다.</li>
 * </ul>
 *
 * <p>날짜는 주입받은 Clock의 시간대(Asia/Seoul) 기준이고, 날이 바뀌면 전체를 비운다.
 * 허용된 요청만 IP 항목을 만들고 그 수는 전체 상한을 넘지 못하므로, 위조된 IP가 아무리 많아도 맵은 하루 최대 GLOBAL_DAILY_LIMIT개다.
 * 호출량이 적어 단순하게 메서드 전체를 동기화한다.
 */
@Component
@RequiredArgsConstructor
public class InstantEvaluationRateLimiter {

    public static final int PER_IP_DAILY_LIMIT = 10;
    public static final int GLOBAL_DAILY_LIMIT = 100;

    static final String PER_IP_LIMIT_MESSAGE =
            "오늘 즉석 평가 횟수(%d회)를 모두 썼어요. 내일 다시 시도해 주세요.".formatted(PER_IP_DAILY_LIMIT);
    static final String GLOBAL_LIMIT_MESSAGE = "오늘 서비스 전체 평가 횟수를 모두 사용했어요. 내일 다시 시도해 주세요.";

    private final Clock clock;

    private final Map<String, Integer> countsByIp = new HashMap<>();
    private LocalDate currentDate;
    private int globalCount;

    // 허용되면 IP·전체 횟수를 1씩 올리고, 상한에 걸리면 아무것도 올리지 않고 예외를 던진다.
    public synchronized void acquire(String clientIp) {
        resetIfDateChanged();

        int ipCount = countsByIp.getOrDefault(clientIp, 0);
        if (ipCount >= PER_IP_DAILY_LIMIT) {
            throw new InstantEvaluationLimitExceededException(PER_IP_LIMIT_MESSAGE);
        }
        if (globalCount >= GLOBAL_DAILY_LIMIT) {
            throw new InstantEvaluationLimitExceededException(GLOBAL_LIMIT_MESSAGE);
        }

        countsByIp.put(clientIp, ipCount + 1);
        globalCount++;
    }

    private void resetIfDateChanged() {
        LocalDate today = LocalDate.now(clock);
        if (!today.equals(currentDate)) {
            currentDate = today;
            countsByIp.clear();
            globalCount = 0;
        }
    }
}
