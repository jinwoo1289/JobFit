package com.jinwoo.jobfit.domain.instant.service;

import com.jinwoo.jobfit.domain.instant.exception.InstantEvaluationLimitExceededException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InstantEvaluationRateLimiterTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Test
    void acquire_overPerIpDailyLimit_throwsWithIpMessage() {
        InstantEvaluationRateLimiter limiter = new InstantEvaluationRateLimiter(clockAt(2026, 12, 16, 10));

        for (int i = 0; i < InstantEvaluationRateLimiter.PER_IP_DAILY_LIMIT; i++) {
            limiter.acquire("1.1.1.1");
        }

        assertThatThrownBy(() -> limiter.acquire("1.1.1.1"))
                .isInstanceOf(InstantEvaluationLimitExceededException.class)
                .hasMessage("오늘 즉석 평가 횟수(10회)를 모두 썼어요. 내일 다시 시도해 주세요.");
        // 다른 IP는 영향을 받지 않는다.
        assertThatCode(() -> limiter.acquire("2.2.2.2")).doesNotThrowAnyException();
    }

    @Test
    void acquire_overGlobalDailyLimit_throwsWithGlobalMessage() {
        InstantEvaluationRateLimiter limiter = new InstantEvaluationRateLimiter(clockAt(2026, 12, 16, 10));

        for (int i = 0; i < InstantEvaluationRateLimiter.GLOBAL_DAILY_LIMIT; i++) {
            limiter.acquire("10.0.0." + i);
        }

        assertThatThrownBy(() -> limiter.acquire("10.0.1.1"))
                .isInstanceOf(InstantEvaluationLimitExceededException.class)
                .hasMessage("오늘 서비스 전체 평가 횟수를 모두 사용했어요. 내일 다시 시도해 주세요.");
    }

    @Test
    void acquire_nextDayInSeoul_resetsCounts() {
        MutableClock clock = new MutableClock(clockAt(2026, 12, 16, 23).instant());
        InstantEvaluationRateLimiter limiter = new InstantEvaluationRateLimiter(clock);
        for (int i = 0; i < InstantEvaluationRateLimiter.PER_IP_DAILY_LIMIT; i++) {
            limiter.acquire("1.1.1.1");
        }
        assertThatThrownBy(() -> limiter.acquire("1.1.1.1")).isInstanceOf(InstantEvaluationLimitExceededException.class);

        // 서울 기준 자정이 지나면 초기화된다 (UTC로는 아직 같은 날인 시각).
        clock.set(clockAt(2026, 12, 17, 0).instant().plusSeconds(60));

        assertThatCode(() -> limiter.acquire("1.1.1.1")).doesNotThrowAnyException();
    }

    @Test
    void acquire_nextDayInSeoul_resetsGlobalCount() {
        MutableClock clock = new MutableClock(clockAt(2026, 12, 16, 23).instant());
        InstantEvaluationRateLimiter limiter = new InstantEvaluationRateLimiter(clock);
        for (int i = 0; i < InstantEvaluationRateLimiter.GLOBAL_DAILY_LIMIT; i++) {
            limiter.acquire("10.0.0." + i);
        }
        assertThatThrownBy(() -> limiter.acquire("10.0.1.1")).hasMessageContaining("서비스 전체");

        clock.set(clockAt(2026, 12, 17, 0).instant().plusSeconds(60));

        // 전날 상한까지 쓴 전체 횟수도 서울 자정이 지나면 초기화된다.
        assertThatCode(() -> limiter.acquire("10.0.1.1")).doesNotThrowAnyException();
    }

    @Test
    void acquire_rejectedRequest_doesNotConsumeGlobalCount() {
        InstantEvaluationRateLimiter limiter = new InstantEvaluationRateLimiter(clockAt(2026, 12, 16, 10));
        for (int i = 0; i < InstantEvaluationRateLimiter.PER_IP_DAILY_LIMIT; i++) {
            limiter.acquire("1.1.1.1");
        }
        // 거부된 요청은 전체 횟수를 줄이지 않는다.
        for (int i = 0; i < 50; i++) {
            assertThatThrownBy(() -> limiter.acquire("1.1.1.1")).isInstanceOf(InstantEvaluationLimitExceededException.class);
        }
        int remainingGlobal = InstantEvaluationRateLimiter.GLOBAL_DAILY_LIMIT - InstantEvaluationRateLimiter.PER_IP_DAILY_LIMIT;
        for (int i = 0; i < remainingGlobal; i++) {
            limiter.acquire("10.0.0." + i);
        }
        assertThatThrownBy(() -> limiter.acquire("10.0.1.1")).hasMessageContaining("서비스 전체");
    }

    private static Clock clockAt(int year, int month, int day, int hour) {
        return Clock.fixed(ZonedDateTime.of(year, month, day, hour, 0, 0, 0, SEOUL).toInstant(), SEOUL);
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        MutableClock(Instant instant) {
            this.instant = instant;
        }

        void set(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return SEOUL;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
